import { useEffect, useMemo, useState } from "react";
import { useOnline, useLedger, useProfile } from "../lib/hooks";
import { putLedger } from "../lib/db";
import { recordSettlement, watchMyClaims, watchSettlements } from "../lib/sync";
import type { ClaimDoc, SettlementDoc } from "../lib/reconcile";
import { randomId } from "../lib/crypto";
import { publicProfile } from "../lib/account";
import { rupees } from "../lib/voucher";
import { buildUpiLink } from "../lib/upi";
import { QRCode } from "../components/QRCode";

interface Owed {
  key: string;
  name: string;
  upi?: string;
  merchantUid?: string;
  voucherIds: string[];
  amount: number;
  claimed: number;
}

const isPhone = /Android|iPhone|iPad/i.test(navigator.userAgent);

export function Settle() {
  const me = useProfile();
  const online = useOnline();
  const ledger = useLedger();
  const [claims, setClaims] = useState<ClaimDoc[]>([]);
  const [settlements, setSettlements] = useState<SettlementDoc[]>([]);
  const [open, setOpen] = useState<string | null>(null);

  useEffect(() => watchMyClaims(me.uid, setClaims), [me.uid]);

  // A voucher made from a spoken shop name has no UPI ID; learn it from the shop's profile once it claims.
  const [shopUpi, setShopUpi] = useState<Record<string, string>>({});
  useEffect(() => {
    const uids = [...new Set(claims.filter((c) => c.role === "payee" && c.merchantUid).map((c) => c.merchantUid!))];
    Promise.all(uids.map(async (uid) => [uid, (await publicProfile(uid))?.upi ?? ""] as const))
      .then((pairs) => setShopUpi(Object.fromEntries(pairs.filter(([, u]) => u))))
      .catch(() => {});
  }, [claims]);
  useEffect(() => watchSettlements("payerUid", me.uid, setSettlements), [me.uid]);

  // When a merchant confirms a UPI payment, mark those vouchers settled on this device.
  useEffect(() => {
    const done = new Set(settlements.filter((s) => s.status === "confirmed").flatMap((s) => s.voucherIds));
    for (const e of ledger) if (done.has(e.id) && e.status !== "settled") putLedger({ ...e, status: "settled" });
  }, [settlements, ledger]);

  const owed = useMemo(() => {
    const merchantByVoucher = new Map(claims.filter((c) => c.role === "payee").map((c) => [c.voucherId, c]));
    const paid = new Set(settlements.filter((s) => s.status !== "requested").flatMap((s) => s.voucherIds));
    const groups = new Map<string, Owed>();
    for (const e of ledger) {
      if (e.direction !== "sent" || e.status === "settled" || paid.has(e.id)) continue;
      const claim = merchantByVoucher.get(e.id);
      const upi =
        e.payload.payee.upi ?? (claim?.payeeUpi || (claim?.merchantUid ? shopUpi[claim.merchantUid] : undefined) || undefined);
      const key = claim?.merchantUid ?? upi ?? e.payload.payee.name.toLowerCase();
      const g = groups.get(key) ?? {
        key,
        name: e.payload.payee.name,
        upi,
        merchantUid: claim?.merchantUid ?? e.payload.payee.uid,
        voucherIds: [],
        amount: 0,
        claimed: 0,
      };
      g.voucherIds.push(e.id);
      g.amount += e.payload.amt;
      if (claim) g.claimed += 1;
      g.upi ??= upi;
      g.merchantUid ??= claim?.merchantUid ?? undefined;
      groups.set(key, g);
    }
    return [...groups.values()].sort((a, b) => b.amount - a.amount);
  }, [ledger, claims, settlements, shopUpi]);

  async function markPaid(o: Owed) {
    if (o.merchantUid) {
      await recordSettlement({ id: randomId(), payerUid: me.uid, merchantUid: o.merchantUid, amount: o.amount, voucherIds: o.voucherIds, status: "paid" });
    }
    setOpen(null);
  }

  const total = owed.reduce((s, o) => s + o.amount, 0);

  return (
    <section className="mx-auto max-w-[560px] space-y-6">
      <div>
        <h2 className="display text-[30px] text-ink">Settle up</h2>
        <p className="mt-1 text-muted">
          Your offline vouchers, combined into one UPI payment per shop. You pay in your own UPI app.
        </p>
      </div>

      <div>
        <p className="text-[14px] text-muted">You owe</p>
        <p className="amount text-[64px] text-ink">{rupees(total)}</p>
      </div>

      {owed.length === 0 ? (
        <p className="text-[18px]">You're all settled.</p>
      ) : (
        <ul className="divide-y divide-rule border-y border-rule">
          {owed.map((o) => {
            const link = o.upi
              ? buildUpiLink({ upi: o.upi, name: o.name, amountPaise: o.amount, note: `FirePay ${o.voucherIds.length} vouchers` })
              : null;
            return (
              <li key={o.key} className="py-3">
                <div className="flex items-center justify-between gap-3">
                  <div>
                    <p className="font-bold">{o.name}</p>
                    <p className="text-[14px] text-muted">
                      {o.voucherIds.length} voucher{o.voucherIds.length > 1 ? "s" : ""}
                      {o.claimed > 0 ? `, ${o.claimed} confirmed by the shop` : ", shop hasn't synced yet"}
                    </p>
                  </div>
                  <span className="amount text-[34px] text-ink">{rupees(o.amount)}</span>
                </div>

                {open === o.key ? (
                  <div className="mt-3 flex flex-col items-center gap-3 rounded-xl bg-white p-4">
                    {link ? (
                      <>
                        {isPhone ? (
                          <a className="btn w-full" href={link}>
                            Open UPI app to pay {rupees(o.amount)}
                          </a>
                        ) : (
                          <>
                            <QRCode value={link} size={220} label={`Pay ${rupees(o.amount)} to ${o.name}`} />
                            <p className="text-center text-[15px] text-muted">Scan with any UPI app on your phone.</p>
                          </>
                        )}
                        <button className="btn btn-quiet w-full" onClick={() => markPaid(o)}>
                          I've paid
                        </button>
                        {!o.merchantUid && <p className="text-center text-[14px] text-muted">The shop confirms once it syncs its vouchers.</p>}
                      </>
                    ) : (
                      <p className="text-center">
                        No UPI ID for {o.name} yet. It appears once the shop syncs, or scan their UPI QR next time you pay.
                      </p>
                    )}
                  </div>
                ) : (
                  <button className="btn mt-2 w-full" onClick={() => setOpen(o.key)} disabled={!online}>
                    {online ? `Pay ${rupees(o.amount)} over UPI` : "Pay when you're online"}
                  </button>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
