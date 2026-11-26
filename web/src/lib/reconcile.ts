// Deterministic cross-device audit. Money math lives here, in code; the cloud model
// (ai/reconcile.ts) only explains the result and flags patterns.

import { decodeVoucher, type VoucherPayload } from "./voucher";

export interface ClaimDoc {
  voucherId: string;
  role: "payer" | "payee";
  uploaderUid: string;
  deviceId: string;
  payerUid: string;
  merchantUid: string | null;
  payeeUpi: string;
  code: string;
  hash: string;
  amt: number;
  ts: number;
}

export interface SettlementDoc {
  id: string;
  payerUid: string;
  merchantUid: string;
  amount: number;
  voucherIds: string[];
  status: "requested" | "paid" | "confirmed";
}

export type AuditFlag =
  | "bad_signature"
  | "duplicate_claim"
  | "copy_mismatch"
  | "unregistered_key"
  | "payee_mismatch"
  | "settled";

export interface AuditRow {
  voucherId: string;
  payload: VoucherPayload | null;
  payerUid: string;
  payerName: string;
  payerUpi: string;
  amountPaise: number;
  ts: number;
  note: string;
  claimDevices: string[];
  buyerCopy: boolean;
  flags: AuditFlag[];
  counted: boolean;
}

export interface CustomerNet {
  payerUid: string;
  name: string;
  upi: string;
  netPaise: number;
  voucherIds: string[];
}

export interface Audit {
  merchantName: string;
  rows: AuditRow[];
  customers: CustomerNet[];
  grossPaise: number;
  netPaise: number;
}

export async function audit(opts: {
  merchantUid: string;
  merchantName: string;
  merchantUpi: string;
  claims: ClaimDoc[];
  settlements: SettlementDoc[];
  registeredKeys: Map<string, string | null>; // payerUid -> registered public key
}): Promise<Audit> {
  const byVoucher = new Map<string, ClaimDoc[]>();
  for (const c of opts.claims) {
    const list = byVoucher.get(c.voucherId) ?? [];
    list.push(c);
    byVoucher.set(c.voucherId, list);
  }
  const settled = new Set(
    opts.settlements.filter((s) => s.status === "confirmed").flatMap((s) => s.voucherIds),
  );

  const rows: AuditRow[] = [];
  for (const [voucherId, list] of byVoucher) {
    const merchantClaims = list.filter((c) => c.role === "payee" && c.merchantUid === opts.merchantUid);
    const buyerCopies = list.filter((c) => c.role === "payer");
    const primary = merchantClaims[0] ?? buyerCopies[0];
    const decoded = await decodeVoucher(primary.code);
    const flags: AuditFlag[] = [];
    const payload = decoded.ok ? decoded.voucher.payload : null;

    if (!decoded.ok) flags.push("bad_signature");
    const devices = [...new Set(merchantClaims.map((c) => c.deviceId))];
    if (devices.length > 1) flags.push("duplicate_claim");
    if (buyerCopies.some((b) => merchantClaims.some((m) => m.hash !== b.hash))) flags.push("copy_mismatch");
    if (payload) {
      const reg = opts.registeredKeys.get(payload.payer.uid);
      if (reg !== undefined && reg !== payload.payer.key) flags.push("unregistered_key");
      const payeeUpi = payload.payee.upi?.toLowerCase();
      if (payeeUpi && opts.merchantUpi && payeeUpi !== opts.merchantUpi.toLowerCase()) flags.push("payee_mismatch");
    }
    if (settled.has(voucherId)) flags.push("settled");

    const blocking: AuditFlag[] = ["bad_signature", "copy_mismatch", "unregistered_key", "payee_mismatch"];
    rows.push({
      voucherId,
      payload,
      payerUid: primary.payerUid,
      payerName: payload?.payer.name ?? "Unknown",
      payerUpi: payload?.payer.upi ?? "",
      amountPaise: payload?.amt ?? primary.amt,
      ts: payload?.ts ?? primary.ts,
      note: payload?.note ?? "",
      claimDevices: devices,
      buyerCopy: buyerCopies.length > 0,
      flags,
      // A voucher claimed on two devices still counts exactly once.
      counted: merchantClaims.length > 0 && !flags.some((f) => blocking.includes(f)),
    });
  }
  rows.sort((a, b) => b.ts - a.ts);

  const customers = new Map<string, CustomerNet>();
  for (const r of rows) {
    if (!r.counted || r.flags.includes("settled")) continue;
    const c = customers.get(r.payerUid) ?? { payerUid: r.payerUid, name: r.payerName, upi: r.payerUpi, netPaise: 0, voucherIds: [] };
    c.netPaise += r.amountPaise;
    c.voucherIds.push(r.voucherId);
    customers.set(r.payerUid, c);
  }

  const counted = rows.filter((r) => r.counted);
  return {
    merchantName: opts.merchantName,
    rows,
    customers: [...customers.values()].sort((a, b) => b.netPaise - a.netPaise),
    grossPaise: counted.reduce((s, r) => s + r.amountPaise, 0),
    netPaise: [...customers.values()].reduce((s, c) => s + c.netPaise, 0),
  };
}

/**
 * Collapse a set of IOUs into the fewest transfers (greedy max-creditor / max-debtor),
 * used for group splits. Amounts in paise.
 */
export function netTransfers(debts: { from: string; to: string; amount: number }[]) {
  const bal = new Map<string, number>();
  for (const d of debts) {
    bal.set(d.from, (bal.get(d.from) ?? 0) - d.amount);
    bal.set(d.to, (bal.get(d.to) ?? 0) + d.amount);
  }
  const debtors = [...bal].filter(([, v]) => v < 0).map(([k, v]) => ({ k, v: -v }));
  const creditors = [...bal].filter(([, v]) => v > 0).map(([k, v]) => ({ k, v }));
  const out: { from: string; to: string; amount: number }[] = [];
  while (debtors.length && creditors.length) {
    debtors.sort((a, b) => b.v - a.v);
    creditors.sort((a, b) => b.v - a.v);
    const d = debtors[0];
    const c = creditors[0];
    const amt = Math.min(d.v, c.v);
    out.push({ from: d.k, to: c.k, amount: amt });
    d.v -= amt;
    c.v -= amt;
    if (d.v === 0) debtors.shift();
    if (c.v === 0) creditors.shift();
  }
  return out;
}
