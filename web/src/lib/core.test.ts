import { describe, expect, it, vi } from "vitest";

vi.mock("./firebase", () => ({ ai: {}, rc: { str: () => "test-model", num: () => 0 } }));

import { generateKeyPair, exportPublicKey } from "./crypto";
import { decodeVoucher, signVoucher, type VoucherPayload } from "./voucher";
import { ruleParse } from "./ai/parse";
import { numericSignals } from "./ai/risk";
import { audit, netTransfers, type ClaimDoc } from "./reconcile";
import { buildUpiLink, parseUpiQr } from "./upi";

async function makeVoucher(over: Partial<VoucherPayload> = {}) {
  const keys = await generateKeyPair();
  const payload: VoucherPayload = {
    v: 1,
    id: "v1",
    ts: 1_700_000_000_000,
    seq: 1,
    dev: "d1",
    payer: { uid: "buyer", name: "Asha", upi: "asha@okbank", key: await exportPublicKey(keys.publicKey) },
    payee: { name: "Ramesh Kirana", upi: "ramesh@okaxis" },
    amt: 18000,
    cur: "INR",
    items: [{ n: "Milk", q: 2 }],
    note: "2 Milk, 1 Bread",
    risk: "L",
    ...over,
  };
  return { keys, signed: await signVoucher(payload, keys.privateKey) };
}

describe("vouchers", () => {
  it("round-trips and verifies offline", async () => {
    const { signed } = await makeVoucher();
    const d = await decodeVoucher(signed.code);
    expect(d.ok).toBe(true);
    if (d.ok) expect(d.voucher.payload.amt).toBe(18000);
  });

  it("rejects a voucher whose amount was edited", async () => {
    const { signed } = await makeVoucher();
    const tampered = signed.body.replace('"amt":18000', '"amt":98000');
    const [prefix, , sig] = signed.code.split(".");
    const b64 = Buffer.from(tampered).toString("base64url");
    const d = await decodeVoucher(`${prefix}.${b64}.${sig}`);
    expect(d.ok).toBe(false);
  });

  it("rejects garbage", async () => {
    expect((await decodeVoucher("hello")).ok).toBe(false);
  });
});

describe("rule parser (offline fallback)", () => {
  it("reads amount, payee and items", () => {
    const b = ruleParse("₹180 Ramesh Kirana, 2 doodh 1 bread");
    expect(b.amount).toBe(180);
    expect(b.payee).toBe("Ramesh Kirana");
    expect(b.items).toEqual([
      { name: "Milk", qty: 2 },
      { name: "Bread", qty: 1 },
    ]);
  });
  it("understands Hindi number words", () => {
    expect(ruleParse("dedh sau auto wale ko").amount).toBe(150);
  });
  it("finds split partners", () => {
    expect(ruleParse("Split ₹600 dinner equally with Rahul and Priya").splitWith).toEqual(["Rahul", "Priya"]);
  });
});

describe("risk gate rules", () => {
  const base = {
    amountPaise: 18000,
    text: "",
    history: [],
    maxVoucherPaise: 200000,
    dailyCapPaise: 500000,
    amountMultiplier: 3,
  };
  it("flags lookalike payee names", () => {
    const s = numericSignals({ ...base, payee: "Ramesh Kiranaa", merchants: [{ name: "Ramesh Kirana", lastSeen: 0 }] });
    expect(s.find((x) => x.kind === "lookalike")?.suggestion).toBe("Ramesh Kirana");
  });
  it("does not flag the exact merchant", () => {
    const s = numericSignals({ ...base, payee: "ramesh kirana", merchants: [{ name: "Ramesh Kirana", lastSeen: 0 }] });
    expect(s).toEqual([]);
  });
  it("enforces the offline voucher cap", () => {
    const s = numericSignals({ ...base, amountPaise: 300000, payee: "X", merchants: [] });
    expect(s.some((x) => x.kind === "cap" && x.level === "H")).toBe(true);
  });
});

describe("reconciliation", () => {
  it("counts a voucher scanned on two merchant devices once and flags it", async () => {
    const { signed } = await makeVoucher();
    const claim = (dev: string): ClaimDoc => ({
      voucherId: "v1",
      role: "payee",
      uploaderUid: "shop",
      deviceId: dev,
      payerUid: "buyer",
      merchantUid: "shop",
      payeeUpi: "ramesh@okaxis",
      code: signed.code,
      hash: signed.hash,
      amt: 18000,
      ts: 1,
    });
    const a = await audit({
      merchantUid: "shop",
      merchantName: "Ramesh Kirana",
      merchantUpi: "ramesh@okaxis",
      claims: [claim("phone"), claim("laptop")],
      settlements: [],
      registeredKeys: new Map([["buyer", signed.payload.payer.key]]),
    });
    expect(a.rows[0].flags).toContain("duplicate_claim");
    expect(a.netPaise).toBe(18000);
  });

  it("refuses vouchers signed with an unregistered key", async () => {
    const { signed } = await makeVoucher();
    const a = await audit({
      merchantUid: "shop",
      merchantName: "R",
      merchantUpi: "ramesh@okaxis",
      claims: [{ voucherId: "v1", role: "payee", uploaderUid: "shop", deviceId: "p", payerUid: "buyer", merchantUid: "shop", payeeUpi: "", code: signed.code, hash: signed.hash, amt: 18000, ts: 1 }],
      settlements: [],
      registeredKeys: new Map([["buyer", "some-other-key"]]),
    });
    expect(a.rows[0].flags).toContain("unregistered_key");
    expect(a.netPaise).toBe(0);
  });

  it("nets group IOUs into the fewest transfers", () => {
    const t = netTransfers([
      { from: "Rahul", to: "Asha", amount: 200 },
      { from: "Priya", to: "Asha", amount: 200 },
      { from: "Asha", to: "Rahul", amount: 100 },
    ]);
    expect(t).toEqual([
      { from: "Priya", to: "Asha", amount: 200 },
      { from: "Rahul", to: "Asha", amount: 100 },
    ]);
  });
});

describe("UPI", () => {
  it("builds and parses standard UPI links", () => {
    const link = buildUpiLink({ upi: "ramesh@okaxis", name: "Ramesh Kirana", amountPaise: 36000, note: "FirePay" });
    expect(link).toContain("am=360.00");
    expect(parseUpiQr(link)).toEqual({ upi: "ramesh@okaxis", name: "Ramesh Kirana" });
  });
});
