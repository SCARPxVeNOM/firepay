import { Schema } from "firebase/ai";
import { hybridModel, InferenceMode, runStructured, type Engine } from "./hybrid";
import { rc } from "../firebase";
import type { Audit } from "../reconcile";
import { rupees } from "../voucher";

export interface ReconcileInsight {
  khataSummary: string;
  hinglishSummary: string;
  anomalies: { voucherIds: string[]; title: string; explanation: string; severity: "low" | "medium" | "high" }[];
  tips: string[];
}

const schema = Schema.object({
  properties: {
    khataSummary: Schema.string({ description: "2-3 sentence plain-English summary of the day's offline sales" }),
    hinglishSummary: Schema.string({ description: "Same summary in simple Hinglish for the shopkeeper" }),
    anomalies: Schema.array({
      items: Schema.object({
        properties: {
          voucherIds: Schema.array({ items: Schema.string() }),
          title: Schema.string(),
          explanation: Schema.string(),
          severity: Schema.enumString({ enum: ["low", "medium", "high"] }),
        },
      }),
    }),
    tips: Schema.array({ items: Schema.string(), description: "At most 2 short, practical tips" }),
  },
});

const SYSTEM = `You are the end-of-day reconciliation auditor for a small Indian merchant who accepts signed offline payment vouchers.
You receive the vouchers synced from all of the merchant's devices plus the results of deterministic checks
(signature validity, duplicate claims across devices, buyer/merchant copy mismatches, unregistered keys).
The settlement numbers are already computed by code. Do NOT recompute or change them; explain them.
Flag anything that looks wrong: duplicates, conflicting copies, unusual amounts or timing, a buyer with many small vouchers
just under limits, or vouchers whose buyer key is not registered. Be specific and cite voucher ids. Keep it short.`;

let model: ReturnType<typeof hybridModel> | null = null;
const getModel = () =>
  (model ??= hybridModel({
    // Cross-device auditing needs visibility no single phone has: cloud only.
    mode: InferenceMode.ONLY_IN_CLOUD,
    system: SYSTEM,
    schema,
    cloudModel: rc.str("cloud_reconcile_model"),
  }));

let backup: ReturnType<typeof hybridModel> | null = null;
const getBackup = () =>
  (backup ??= hybridModel({ mode: InferenceMode.ONLY_IN_CLOUD, system: SYSTEM, schema, cloudModel: rc.str("cloud_fallback_model") }));

export async function explainAudit(audit: Audit): Promise<{ insight: ReconcileInsight; engine: Engine; ms: number }> {
  const brief = {
    merchant: audit.merchantName,
    totals: { gross: rupees(audit.grossPaise), payable: rupees(audit.netPaise), vouchers: audit.rows.length },
    perCustomer: audit.customers.map((c) => ({ name: c.name, upi: c.upi, owes: rupees(c.netPaise), vouchers: c.voucherIds.length })),
    vouchers: audit.rows.map((r) => ({
      id: r.voucherId,
      buyer: r.payerName,
      amount: rupees(r.amountPaise),
      time: new Date(r.ts).toLocaleString("en-IN"),
      note: r.note,
      devicesClaimed: r.claimDevices,
      buyerCopySynced: r.buyerCopy,
      flags: r.flags,
    })),
  };
  const { data, engine, ms } = await runStructured<ReconcileInsight>("reconcile", getModel(), JSON.stringify(brief), getBackup);
  return { insight: data, engine, ms };
}
