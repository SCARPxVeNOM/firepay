import { useCallback, useState } from "react";
import { Check, X } from "lucide-react";
import { decodeVoucher, rupees, type SignedVoucher } from "../lib/voucher";
import { getLedger, putLedger } from "../lib/db";
import { rc } from "../lib/firebase";
import { useProfile } from "../lib/hooks";
import { buildUpiLink } from "../lib/upi";
import { norm, similarity } from "../lib/ai/risk";
import { QRCode } from "../components/QRCode";
import { Scanner } from "../components/Scanner";
import { Stamp, VoucherSlip } from "../components/VoucherSlip";

type Check = { ok: boolean; text: string; blocking?: boolean };

export function Collect() {
  const me = useProfile();
  const [result, setResult] = useState<{ voucher?: SignedVoucher; error?: string; checks: Check[]; ms: number } | null>(null);
  const [accepted, setAccepted] = useState(false);
  const [showShopQr, setShowShopQr] = useState(false);

  const onScan = useCallback(
    async (text: string) => {
      setAccepted(false);
      const t0 = performance.now();
      const d = await decodeVoucher(text);
      const ms = Math.max(1, Math.round(performance.now() - t0));
      if (!d.ok) {
        setResult({ error: d.reason, checks: [], ms });
        return;
      }
      const p = d.voucher.payload;
      const checks: Check[] = [{ ok: true, text: "Signature valid, nothing was changed after signing" }];

      const forMe = p.payee.upi
        ? p.payee.upi.toLowerCase() === me.upi
        : norm(p.payee.name) === norm(me.name) || similarity(norm(p.payee.name), norm(me.name)) > 0.75;
      checks.push(
        forMe
          ? { ok: true, text: `Made out to you${p.payee.upi ? ` (${p.payee.upi})` : ""}` }
          : { ok: false, text: `Made out to "${p.payee.name}${p.payee.upi ? `, ${p.payee.upi}` : ""}", not your shop`, blocking: !!p.payee.upi },
      );

      const max = rc.num("offline_voucher_max_inr") * 100;
      checks.push(
        p.amt <= max
          ? { ok: true, text: `Within the ₹${max / 100} offline limit` }
          : { ok: false, text: `Over the ₹${max / 100} offline limit`, blocking: true },
      );

      const existing = await getLedger(p.id);
      if (existing?.direction === "sent") checks.push({ ok: false, text: "You signed this voucher yourself", blocking: true });
      else if (existing) checks.push({ ok: false, text: "Already accepted on this device", blocking: true });

      const ageH = (Date.now() - p.ts) / 3600_000;
      if (ageH > 72) checks.push({ ok: false, text: `Signed ${Math.round(ageH / 24)} days ago` });
      if (p.risk === "H") checks.push({ ok: false, text: "Buyer's own safety check flagged this as high risk" });

      setResult({ voucher: d.voucher, checks, ms });
    },
    [me],
  );

  async function accept() {
    const v = result?.voucher;
    if (!v) return;
    await putLedger({
      id: v.payload.id,
      direction: "received",
      code: v.code,
      hash: v.hash,
      payload: v.payload,
      status: "pending",
      createdAt: Date.now(),
    });
    setAccepted(true);
  }

  const blocked = result?.checks.some((c) => c.blocking);

  return (
    <section className="mx-auto max-w-[440px] space-y-6">
      <div className="flex items-end justify-between gap-3">
        <div>
          <h2 className="display text-[30px] text-ink">Collect a voucher</h2>
          <p className="mt-1 text-muted">Scan the buyer's QR. Checking it needs no internet.</p>
        </div>
        <button className="btn btn-quiet min-h-10 shrink-0 px-3 text-[15px]" onClick={() => setShowShopQr((s) => !s)}>
          {showShopQr ? "Hide" : "My shop QR"}
        </button>
      </div>

      {showShopQr && (
        <div className="flex flex-col items-center gap-2 rounded-xl bg-white p-4">
          <QRCode value={buildUpiLink({ upi: me.upi, name: me.name, amountPaise: 0, note: "FirePay" }).replace(/&am=0\.00/, "")} size={240} label="Your UPI QR" />
          <p className="text-center text-[15px] text-muted">
            A standard UPI QR. Buyers scan it to fill in your name and UPI ID, online or offline.
          </p>
        </div>
      )}

      {!result || accepted ? (
        <>
          {accepted && result?.voucher && (
            <VoucherSlip
              copy="merchant"
              payload={result.voucher.payload}
              stamp={<Stamp>Received</Stamp>}
              footer={<p className="text-[15px] text-muted">Added to today's khata. It syncs and settles when you're online.</p>}
            />
          )}
          <Scanner hint="Hold the buyer's FirePay QR inside the frame" onResult={onScan} />
        </>
      ) : result.error ? (
        <div className="space-y-4">
          <div className="rounded-xl border-2 border-stamp bg-white p-5">
            <Stamp tone="bad">Rejected</Stamp>
            <p className="mt-3 text-[18px] font-bold text-stamp">{result.error}</p>
            <p className="mt-1 text-muted">Don't hand over goods for this code. Ask the buyer to make a fresh voucher.</p>
          </div>
          <button className="btn w-full" onClick={() => setResult(null)}>
            Scan again
          </button>
        </div>
      ) : (
        result.voucher && (
          <div className="space-y-4">
            <VoucherSlip
              copy="merchant"
              payload={result.voucher.payload}
              stamp={<Stamp tone={blocked ? "bad" : "ok"}>{blocked ? "Problem" : "Verified offline"}</Stamp>}
              footer={
                <ul className="space-y-1.5">
                  {result.checks.map((c, i) => (
                    <li key={i} className="flex items-start gap-2 text-[16px]">
                      {c.ok ? (
                        <Check size={18} className="mt-0.5 shrink-0 text-ok" aria-label="Pass" />
                      ) : (
                        <X size={18} className="mt-0.5 shrink-0 text-stamp" aria-label="Problem" />
                      )}
                      {c.text}
                    </li>
                  ))}
                  <li className="pt-1 text-[13px] text-muted">Checked on this device in {result.ms} ms.</li>
                </ul>
              }
            />
            <div className="flex gap-2">
              <button className="btn btn-quiet flex-1" onClick={() => setResult(null)}>
                Cancel
              </button>
              <button className="btn flex-1" onClick={accept} disabled={blocked}>
                Accept {rupees(result.voucher.payload.amt)}
              </button>
            </div>
          </div>
        )
      )}
    </section>
  );
}
