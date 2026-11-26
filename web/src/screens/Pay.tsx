import { useEffect, useRef, useState } from "react";
import { Camera, Check, Copy, Mic, MicOff, ScanLine, ShieldAlert, ShieldCheck } from "lucide-react";
import { parseBill, type ParsedBill } from "../lib/ai/parse";
import { assessRisk, type RiskReport } from "../lib/ai/risk";
import { checkReceipt, receiptMatches, type ReceiptCheck } from "../lib/ai/receipt";
import type { Engine } from "../lib/ai/hybrid";
import { allLedger, deviceId, knownMerchants, nextSeq, putLedger, rememberMerchant, type KnownMerchant } from "../lib/db";
import { signingKey } from "../lib/account";
import { rc, configReady } from "../lib/firebase";
import { useOnline, useProfile } from "../lib/hooks";
import { randomId } from "../lib/crypto";
import { rupees, signVoucher, toPaise, type SignedVoucher } from "../lib/voucher";
import { parseUpiQr } from "../lib/upi";
import { listen, voiceSupported } from "../lib/voice";
import { EngineChip } from "../components/EngineChip";
import { QRCode } from "../components/QRCode";
import { Scanner } from "../components/Scanner";
import { Stamp, VoucherSlip } from "../components/VoucherSlip";

interface Draft {
  bill: ParsedBill;
  engine: Engine;
  ms: number;
  payeeUpi?: string;
  payeeUid?: string;
}

const EXAMPLES = ["₹180 Ramesh Kirana, 2 doodh 1 bread", "Sharma chai stall ko 40 rupay, 2 chai", "dedh sau auto wale Raju ko"];

export function Pay() {
  const me = useProfile();
  const online = useOnline();
  const [text, setText] = useState("");
  const [busy, setBusy] = useState<string | null>(null);
  const [draft, setDraft] = useState<Draft | null>(null);
  const [risk, setRisk] = useState<RiskReport | null>(null);
  const [receipt, setReceipt] = useState<ReceiptCheck | null>(null);
  const [receiptErr, setReceiptErr] = useState<string | null>(null);
  const [override, setOverride] = useState(false);
  const [issued, setIssued] = useState<SignedVoucher | null>(null);
  const [merchants, setMerchants] = useState<KnownMerchant[]>([]);
  const [scanShop, setScanShop] = useState(false);
  const [listening, setListening] = useState(false);
  const [voiceMsg, setVoiceMsg] = useState<string | null>(null);
  const stopVoice = useRef<() => void>(() => {});
  const receiptMatch = !!receipt && !!draft && receiptMatches(receipt.read, draft.bill.amount);

  useEffect(() => {
    knownMerchants().then(setMerchants);
  }, [issued]);

  async function makeDraft(input = text) {
    if (!input.trim()) return;
    setBusy("Reading your bill…");
    setRisk(null);
    setReceipt(null);
    setOverride(false);
    const { bill, engine, ms } = await parseBill(input);
    const known = merchants.find((m) => m.name.toLowerCase() === bill.payee.toLowerCase());
    const d: Draft = { bill, engine, ms, payeeUpi: draft?.payeeUpi ?? known?.upi, payeeUid: known?.uid };
    if (draft?.payeeUpi && !bill.payee) d.bill.payee = draft.bill.payee;
    setDraft(d);
    setBusy(null);
    await runRisk(d, input);
  }

  async function runRisk(d: Draft, note = text) {
    setBusy("Checking safety on this device…");
    await configReady;
    const r = await assessRisk({
      amountPaise: toPaise(d.bill.amount),
      payee: d.bill.payee,
      text: note,
      history: await allLedger(),
      merchants,
      maxVoucherPaise: rc.num("offline_voucher_max_inr") * 100,
      dailyCapPaise: rc.num("offline_daily_cap_inr") * 100,
      amountMultiplier: rc.num("risk_amount_multiplier"),
    });
    setRisk(r);
    setBusy(null);
  }

  function edit(patch: Partial<ParsedBill>) {
    if (!draft) return;
    const next = { ...draft, bill: { ...draft.bill, ...patch } };
    setDraft(next);
    setRisk(null);
  }

  async function approve() {
    if (!draft || !risk) return;
    setBusy("Signing voucher…");
    const payload = {
      v: 1 as const,
      id: randomId(),
      ts: Date.now(),
      seq: await nextSeq(),
      dev: await deviceId(),
      payer: { uid: me.uid, name: me.name, upi: me.upi, key: me.publicKey },
      payee: {
        name: draft.bill.payee,
        ...(draft.payeeUpi ? { upi: draft.payeeUpi } : {}),
        ...(draft.payeeUid ? { uid: draft.payeeUid } : {}),
      },
      amt: toPaise(draft.bill.amount),
      cur: "INR" as const,
      items: draft.bill.items.map((i) => ({ n: i.name, q: i.qty })),
      note: draft.bill.note,
      risk: risk.level,
    };
    const signed = await signVoucher(payload, await signingKey());
    await putLedger({
      id: payload.id,
      direction: "sent",
      code: signed.code,
      hash: signed.hash,
      payload,
      status: "pending",
      createdAt: payload.ts,
      risk,
      ...(receipt
        ? { receiptCheck: { total: receipt.read.total, match: receiptMatches(receipt.read, draft.bill.amount), source: receipt.engine } }
        : {}),
    });
    if (payload.payee.name) await rememberMerchant({ name: payload.payee.name, upi: payload.payee.upi, uid: payload.payee.uid });
    setIssued(signed);
    setBusy(null);
  }

  function reset() {
    setIssued(null);
    setDraft(null);
    setRisk(null);
    setReceipt(null);
    setText("");
  }

  function toggleVoice() {
    if (listening) {
      stopVoice.current();
      return;
    }
    setVoiceMsg(null);
    setListening(true);
    let latest = "";
    const { stop, local } = listen({
      onText: (t) => {
        latest = t;
        setText(t);
      },
      onEnd: (err) => {
        setListening(false);
        if (err) setVoiceMsg(err);
        else if (latest) makeDraft(latest);
      },
    });
    stopVoice.current = stop;
    local.then((l) => setVoiceMsg(l ? "Listening on this device" : online ? "Listening (cloud speech)" : null));
  }

  async function onReceipt(file: File) {
    if (!draft) return;
    setReceiptErr(null);
    setBusy("Reading the bill photo…");
    try {
      setReceipt(await checkReceipt(file, draft.bill.amount));
    } catch (e) {
      setReceiptErr(
        online
          ? `Couldn't read that photo: ${(e as Error).message.slice(0, 120)}`
          : "You're offline and this device has no image model. Try again when you have signal.",
      );
    }
    setBusy(null);
  }

  // ---------------- issued: show the QR ----------------
  if (issued) {
    return (
      <section className="mx-auto max-w-[440px] space-y-5">
        <h2 className="display text-[30px] text-ink">Show this to the shopkeeper</h2>
        <div className="flex justify-center">
          <QRCode value={issued.code} size={300} label={`Voucher for ${rupees(issued.payload.amt)} to ${issued.payload.payee.name}`} />
        </div>
        <VoucherSlip
          payload={issued.payload}
          copy="buyer"
          stamp={<Stamp>Signed</Stamp>}
          footer={
            <p className="text-[15px] text-muted">
              Saved on this phone. It settles over UPI next time you're online.
            </p>
          }
        />
        <div className="flex gap-2">
          <button className="btn btn-quiet flex-1" onClick={() => navigator.clipboard.writeText(issued.code)}>
            <Copy size={18} aria-hidden /> Copy code
          </button>
          <button className="btn flex-1" onClick={reset}>
            <Check size={18} aria-hidden /> Done
          </button>
        </div>
      </section>
    );
  }

  const riskTone = risk?.level === "H" ? "bad" : risk?.level === "M" ? "warn" : "ok";
  // Offline limits are hard stops: unlike other high-risk signals they can't be overridden.
  const capped = !!risk?.signals.some((s) => s.kind === "cap");

  return (
    <section className="mx-auto max-w-[440px] space-y-6">
      {/* ---------- compose ---------- */}
      <div>
        <h2 className="display text-[30px] text-ink">What are you paying for?</h2>
        <p className="mt-1 text-muted">Say it or type it the way you'd tell the shopkeeper. Hinglish is fine.</p>

        <form
          className="mt-4 space-y-3"
          onSubmit={(e) => {
            e.preventDefault();
            makeDraft();
          }}
        >
          <div className="relative">
            <textarea
              className="field min-h-[96px] resize-none pr-14 text-[19px]"
              value={text}
              onChange={(e) => setText(e.target.value)}
              placeholder="₹180 Ramesh Kirana, 2 milk 1 bread"
              aria-label="Bill"
            />
            {voiceSupported && (
              <button
                type="button"
                onClick={toggleVoice}
                className={`absolute right-2 top-2 grid h-11 w-11 place-items-center rounded-full ${listening ? "bg-stamp text-white" : "bg-ink/8 text-ink"}`}
                aria-label={listening ? "Stop listening" : "Speak the bill"}
              >
                {listening ? <MicOff size={20} /> : <Mic size={20} />}
              </button>
            )}
          </div>
          {voiceMsg && <p className="text-[14px] text-muted">{voiceMsg}</p>}

          <div className="flex flex-wrap gap-2">
            {EXAMPLES.map((ex) => (
              <button
                type="button"
                key={ex}
                className="rounded-full border border-rule bg-white/60 px-3 py-1 text-[14px] text-ink hover:border-ink"
                onClick={() => {
                  setText(ex);
                  makeDraft(ex);
                }}
              >
                {ex}
              </button>
            ))}
          </div>

          <div className="flex gap-2">
            <button className="btn flex-1" disabled={!text.trim() || !!busy}>
              Make voucher
            </button>
            <button type="button" className="btn btn-quiet" onClick={() => setScanShop((s) => !s)}>
              <ScanLine size={18} aria-hidden /> Shop QR
            </button>
          </div>
        </form>

        {scanShop && (
          <div className="mt-4">
            <Scanner
              hint="Point at the shop's UPI QR sticker. Works offline."
              onResult={(t) => {
                const p = parseUpiQr(t);
                setScanShop(false);
                if (!p) return;
                rememberMerchant({ name: p.name, upi: p.upi }).then(() => knownMerchants().then(setMerchants));
                setDraft((d) =>
                  d
                    ? { ...d, payeeUpi: p.upi, bill: { ...d.bill, payee: p.name } }
                    : { bill: { amount: 0, payee: p.name, items: [], note: "", splitWith: [] }, engine: "rules", ms: 0, payeeUpi: p.upi },
                );
              }}
            />
          </div>
        )}
      </div>

      {busy && (
        <p role="status" className="animate-pulse text-ink">
          {busy}
        </p>
      )}

      {/* ---------- review ---------- */}
      {draft && (
        <div className="space-y-4">
          <div className="flex items-center justify-between">
            <h3 className="text-[19px] font-bold">Check the voucher</h3>
            {draft.ms > 0 && <EngineChip engine={draft.engine} ms={draft.ms} />}
          </div>
          <VoucherSlip
            copy="buyer"
            payload={{
              seq: 0,
              ts: Date.now(),
              payee: { name: draft.bill.payee, upi: draft.payeeUpi },
              payer: { uid: me.uid, name: me.name, upi: me.upi, key: "" },
              amt: toPaise(draft.bill.amount || 0),
              items: draft.bill.items.map((i) => ({ n: i.name, q: i.qty })),
              note: draft.bill.note,
            }}
          />

          <div className="grid grid-cols-[1fr_8rem] gap-2">
            <label>
              <span className="mb-1 block text-[14px] text-muted">Paying</span>
              <input className="field" value={draft.bill.payee} onChange={(e) => edit({ payee: e.target.value })} />
            </label>
            <label>
              <span className="mb-1 block text-[14px] text-muted">Amount ₹</span>
              <input
                className="field tabular-nums"
                inputMode="decimal"
                value={draft.bill.amount || ""}
                onChange={(e) => edit({ amount: parseFloat(e.target.value) || 0 })}
              />
            </label>
          </div>

          {!risk && !busy && (
            <button className="btn btn-quiet w-full" onClick={() => runRisk(draft)} disabled={!draft.bill.amount}>
              Run safety check
            </button>
          )}

          {risk && (
            <div
              className="rounded-xl border-2 p-4"
              style={{
                borderColor: riskTone === "bad" ? "var(--color-stamp)" : riskTone === "warn" ? "var(--color-warn)" : "var(--color-ok)",
              }}
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="inline-flex items-center gap-2 text-[19px] font-bold" style={{ color: riskTone === "bad" ? "var(--color-stamp)" : riskTone === "warn" ? "var(--color-warn)" : "var(--color-ok)" }}>
                  {risk.level === "L" ? <ShieldCheck aria-hidden /> : <ShieldAlert aria-hidden />}
                  {risk.level === "L" ? "Low risk" : risk.level === "M" ? "Medium risk" : "High risk"}
                </span>
                <EngineChip engine={risk.engine} ms={risk.ms} />
              </div>
              {risk.signals.length > 0 ? (
                <ul className="mt-2 space-y-1.5">
                  {risk.signals.map((s, i) => (
                    <li key={i} className="text-[16px]">
                      {s.message}
                      {s.suggestion && (
                        <button className="ml-2 font-bold text-ink underline" onClick={() => edit({ payee: s.suggestion })}>
                          Use {s.suggestion}
                        </button>
                      )}
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="mt-1 text-[16px] text-muted">Amount, payee and note look normal for you.</p>
              )}
              <p className="mt-2 text-[13px] text-muted">Your spending history never leaves this device for this check.</p>
            </div>
          )}

          {/* receipt check */}
          <div className="rounded-xl bg-white/60 p-4">
            <div className="flex items-center justify-between gap-2">
              <span className="font-bold">Match against the bill photo</span>
              <label className="btn btn-quiet min-h-10 cursor-pointer px-3 text-[15px]">
                <Camera size={17} aria-hidden /> Photo
                <input type="file" accept="image/*" capture="environment" className="sr-only" onChange={(e) => e.target.files?.[0] && onReceipt(e.target.files[0])} />
              </label>
            </div>
            {receipt && (
              <div className="mt-3 space-y-1">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-bold" style={{ color: receiptMatch ? "var(--color-ok)" : "var(--color-stamp)" }}>
                    {receiptMatch
                      ? `Bill total ₹${receipt.read.total} matches`
                      : `Bill says ₹${receipt.read.total}, voucher is ₹${draft.bill.amount}`}
                  </span>
                  <EngineChip engine={receipt.engine} ms={receipt.ms} />
                </div>
                {receipt.read.lineItems.length > 0 && (
                  <p className="text-[15px] text-muted">{receipt.read.lineItems.map((l) => `${l.qty} ${l.name} ₹${l.amount}`).join(", ")}</p>
                )}
                {!receiptMatch && (
                  <button className="text-[15px] font-bold text-ink underline" onClick={() => edit({ amount: receipt.read.total })}>
                    Use ₹{receipt.read.total}
                  </button>
                )}
              </div>
            )}
            {receiptErr && <p className="mt-2 text-[15px] text-stamp">{receiptErr}</p>}
          </div>

          {risk?.level === "H" && !capped && (
            <label className="flex items-start gap-3 text-[16px]">
              <input type="checkbox" className="mt-1.5 h-5 w-5 accent-[var(--color-stamp)]" checked={override} onChange={(e) => setOverride(e.target.checked)} />
              I know who I'm paying and nobody is pressuring me to send this.
            </label>
          )}

          <button
            className={`btn w-full ${risk?.level === "H" ? "btn-danger" : ""}`}
            disabled={!risk || !!busy || capped || !draft.bill.amount || !draft.bill.payee || (risk.level === "H" && !override)}
            onClick={approve}
          >
            Approve and show QR
          </button>
        </div>
      )}
    </section>
  );
}
