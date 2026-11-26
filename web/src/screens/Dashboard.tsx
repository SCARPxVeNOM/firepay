import { useEffect, useMemo, useState } from "react";
import { AlertTriangle, Sparkles } from "lucide-react";
import { useOnline, useProfile } from "../lib/hooks";
import { recordSettlement, watchMerchantClaims, watchSettlements } from "../lib/sync";
import { audit, type Audit, type AuditFlag, type ClaimDoc, type SettlementDoc } from "../lib/reconcile";
import { registeredKey } from "../lib/account";
import { explainAudit, type ReconcileInsight } from "../lib/ai/reconcile";
import type { Engine } from "../lib/ai/hybrid";
import { randomId } from "../lib/crypto";
import { rupees } from "../lib/voucher";
import { buildUpiLink } from "../lib/upi";
import { EngineChip } from "../components/EngineChip";
import { QRCode } from "../components/QRCode";

const FLAG_TEXT: Record<AuditFlag, string> = {
  bad_signature: "Signature invalid",
  duplicate_claim: "Scanned on 2+ devices, counted once",
  copy_mismatch: "Buyer's copy differs",
  unregistered_key: "Buyer key not registered",
  payee_mismatch: "Made out to another UPI ID",
  settled: "Settled",
};

export function Dashboard() {
  const me = useProfile();
  const online = useOnline();
  const [claims, setClaims] = useState<ClaimDoc[]>([]);
  const [settlements, setSettlements] = useState<SettlementDoc[]>([]);
  const [report, setReport] = useState<Audit | null>(null);
  const [insight, setInsight] = useState<{ data: ReconcileInsight; engine: Engine; ms: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [collecting, setCollecting] = useState<string | null>(null);

  useEffect(() => watchMerchantClaims(me.uid, setClaims), [me.uid]);
  useEffect(() => watchSettlements("merchantUid", me.uid, setSettlements), [me.uid]);

  useEffect(() => {
    (async () => {
      const keys = new Map<string, string | null>();
      if (navigator.onLine) {
        for (const uid of new Set(claims.map((c) => c.payerUid))) {
          try {
            keys.set(uid, await registeredKey(uid));
          } catch {
            /* offline or denied: leave unknown */
          }
        }
      }
      setReport(await audit({ merchantUid: me.uid, merchantName: me.name, merchantUpi: me.upi, claims, settlements, registeredKeys: keys }));
    })();
  }, [claims, settlements, me]);

  const buyerPaid = useMemo(() => settlements.filter((s) => s.status === "paid"), [settlements]);

  async function reconcile() {
    if (!report) return;
    setBusy(true);
    setErr(null);
    try {
      const r = await explainAudit(report);
      setInsight({ data: r.insight, engine: r.engine, ms: r.ms });
    } catch (e) {
      setErr(`Reconciliation failed: ${(e as Error).message.slice(0, 160)}`);
    }
    setBusy(false);
  }

  async function markReceived(payerUid: string, amount: number, voucherIds: string[], existingId?: string) {
    await recordSettlement({ id: existingId ?? randomId(), payerUid, merchantUid: me.uid, amount, voucherIds, status: "confirmed" });
    setCollecting(null);
  }

  if (!report) return null;
  const flagged = report.rows.filter((r) => r.flags.some((f) => f !== "settled"));

  return (
    <div className="space-y-8">
      <section className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="display text-[30px] text-ink">{me.name}'s shop</h2>
          <p className="mt-1 text-muted">Vouchers synced from all your devices. Totals are computed in code; the AI explains them.</p>
        </div>
        <dl className="flex gap-8">
          <div>
            <dt className="text-[14px] text-muted">To collect</dt>
            <dd className="amount text-[54px] text-ink">{rupees(report.netPaise)}</dd>
          </div>
          <div>
            <dt className="text-[14px] text-muted">Vouchers</dt>
            <dd className="amount text-[54px] text-ink">{report.rows.length}</dd>
          </div>
        </dl>
      </section>

      {buyerPaid.length > 0 && (
        <section className="rounded-xl border-2 border-ok bg-white p-4">
          <h3 className="font-bold">Buyers say they've paid</h3>
          <ul className="mt-2 space-y-2">
            {buyerPaid.map((s) => {
              const name = report.rows.find((r) => r.payerUid === s.payerUid)?.payerName ?? "Buyer";
              return (
                <li key={s.id} className="flex flex-wrap items-center justify-between gap-2">
                  <span>
                    {name} paid {rupees(s.amount)} over UPI. Check your bank app, then confirm.
                  </span>
                  <button className="btn min-h-10 px-3 text-[15px]" onClick={() => markReceived(s.payerUid, s.amount, s.voucherIds, s.id)}>
                    Confirm received
                  </button>
                </li>
              );
            })}
          </ul>
        </section>
      )}

      <div className="grid gap-8 lg:grid-cols-[1fr_1fr]">
        <section>
          <h3 className="text-[21px] font-bold">Who owes you</h3>
          {report.customers.length === 0 ? (
            <p className="mt-2">Nothing to collect. Vouchers you accept appear here once they sync.</p>
          ) : (
            <ul className="mt-2 divide-y divide-rule border-y border-rule">
              {report.customers.map((c) => (
                <li key={c.payerUid} className="py-3">
                  <div className="flex items-center justify-between gap-3">
                    <div>
                      <p className="font-bold">{c.name}</p>
                      <p className="text-[14px] text-muted">
                        {c.voucherIds.length} voucher{c.voucherIds.length > 1 ? "s" : ""} netted into one payment
                      </p>
                    </div>
                    <span className="amount text-[34px] text-ink">{rupees(c.netPaise)}</span>
                  </div>
                  {collecting === c.payerUid ? (
                    <div className="mt-3 flex flex-col items-center gap-3 rounded-xl bg-white p-4">
                      <QRCode
                        value={buildUpiLink({ upi: me.upi, name: me.name, amountPaise: c.netPaise, note: `FirePay ${c.voucherIds.length} vouchers` })}
                        size={220}
                        label={`UPI request for ${rupees(c.netPaise)}`}
                      />
                      <p className="text-center text-[15px] text-muted">{c.name} scans this with any UPI app to pay {rupees(c.netPaise)}.</p>
                      <div className="flex w-full gap-2">
                        <button className="btn btn-quiet flex-1" onClick={() => setCollecting(null)}>
                          Close
                        </button>
                        <button className="btn flex-1" onClick={() => markReceived(c.payerUid, c.netPaise, c.voucherIds)}>
                          Mark received
                        </button>
                      </div>
                    </div>
                  ) : (
                    <button className="btn btn-quiet mt-2 min-h-10 w-full text-[15px]" onClick={() => setCollecting(c.payerUid)}>
                      Collect over UPI
                    </button>
                  )}
                </li>
              ))}
            </ul>
          )}
        </section>

        <section>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="text-[21px] font-bold">End-of-day check</h3>
            {insight && <EngineChip engine={insight.engine} ms={insight.ms} />}
          </div>
          <p className="mt-1 text-[15px] text-muted">
            Cross-checks every device's copy for duplicates and conflicts. Runs in the cloud because no single phone can see
            all copies.
          </p>
          <button className="btn mt-3 w-full" onClick={reconcile} disabled={busy || !online || report.rows.length === 0}>
            <Sparkles size={18} aria-hidden />
            {busy ? "Reconciling…" : online ? "Reconcile today's khata" : "Needs internet"}
          </button>
          {err && <p className="mt-2 text-[15px] text-stamp">{err}</p>}

          {insight && (
            <div className="mt-4 space-y-3">
              <p className="text-[17px]">{insight.data.khataSummary}</p>
              <p className="rounded-lg bg-chit/70 p-3 text-[17px] text-ink">{insight.data.hinglishSummary}</p>
              {insight.data.anomalies.map((a, i) => (
                <div key={i} className="border-l-4 pl-3" style={{ borderColor: a.severity === "high" ? "var(--color-stamp)" : "var(--color-warn)" }}>
                  <p className="font-bold">{a.title}</p>
                  <p className="text-[15px]">{a.explanation}</p>
                </div>
              ))}
              {insight.data.tips.map((t, i) => (
                <p key={i} className="text-[15px] text-muted">
                  {t}
                </p>
              ))}
            </div>
          )}
        </section>
      </div>

      <section>
        <h3 className="text-[21px] font-bold">All synced vouchers</h3>
        {flagged.length > 0 && (
          <p className="mt-1 inline-flex items-center gap-1.5 text-stamp">
            <AlertTriangle size={16} aria-hidden /> {flagged.length} need{flagged.length === 1 ? "s" : ""} a look
          </p>
        )}
        <div className="mt-2 overflow-x-auto">
          <table className="w-full min-w-[560px] text-left text-[15px]">
            <thead className="text-muted">
              <tr className="border-b border-rule">
                <th className="py-2 font-medium">Buyer</th>
                <th className="py-2 font-medium">When</th>
                <th className="py-2 font-medium">Note</th>
                <th className="py-2 font-medium">Checks</th>
                <th className="py-2 text-right font-medium">Amount</th>
              </tr>
            </thead>
            <tbody>
              {report.rows.map((r) => (
                <tr key={r.voucherId} className="border-b border-rule align-top">
                  <td className="py-2 font-medium">{r.payerName}</td>
                  <td className="py-2 tabular-nums">{new Date(r.ts).toLocaleTimeString("en-IN", { hour: "2-digit", minute: "2-digit" })}</td>
                  <td className="py-2">{r.note}</td>
                  <td className="py-2">
                    {r.flags.length === 0 ? (
                      <span className="text-ok">{r.buyerCopy ? "Both copies match" : "Valid"}</span>
                    ) : (
                      r.flags.map((f) => (
                        <span key={f} className={`block ${f === "settled" ? "text-ok" : "text-stamp"}`}>
                          {FLAG_TEXT[f]}
                        </span>
                      ))
                    )}
                  </td>
                  <td className={`py-2 text-right font-bold tabular-nums ${r.counted ? "" : "text-muted line-through"}`}>{rupees(r.amountPaise)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
