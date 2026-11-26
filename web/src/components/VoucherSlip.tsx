import type { ReactNode } from "react";
import { rupees, type VoucherPayload } from "../lib/voucher";

/**
 * The voucher as a bill-book slip. Buyer's copy is yellow; the merchant's
 * received copy is the pink duplicate.
 */
export function VoucherSlip({
  payload,
  copy,
  stamp,
  footer,
}: {
  payload: Pick<VoucherPayload, "seq" | "ts" | "payee" | "payer" | "amt" | "items" | "note">;
  copy: "buyer" | "merchant";
  stamp?: ReactNode;
  footer?: ReactNode;
}) {
  const when = new Date(payload.ts);
  const items = payload.items.length
    ? payload.items.map((i) => `${i.q} ${i.n}`).join(", ")
    : payload.note;
  return (
    <div className={`slip ${copy === "merchant" ? "dupe" : ""} relative rounded-t-md px-5 pt-4 text-text`}>
      <div className="flex items-baseline justify-between text-[15px] text-muted">
        <span>
          No. <span className="font-bold text-ink tabular-nums">{String(payload.seq).padStart(4, "0")}</span>
        </span>
        <time dateTime={when.toISOString()} className="tabular-nums">
          {when.toLocaleDateString("en-IN", { day: "numeric", month: "short" })},{" "}
          {when.toLocaleTimeString("en-IN", { hour: "2-digit", minute: "2-digit" })}
        </time>
      </div>

      <dl className="mt-3 grid grid-cols-[3.2rem_1fr] gap-y-1 text-[17px]">
        <dt className="text-muted">To</dt>
        <dd className="font-bold text-ink">
          {payload.payee.name || "—"}
          {payload.payee.upi && <span className="ml-2 font-normal text-muted text-[15px]">{payload.payee.upi}</span>}
        </dd>
        <dt className="text-muted">From</dt>
        <dd className="text-ink">{payload.payer.name}</dd>
      </dl>

      <div className="amount mt-3 text-[76px] text-ink">{rupees(payload.amt)}</div>
      {items && <p className="mt-2 text-[17px] text-ink">{items}</p>}

      {stamp && <div className="pointer-events-none absolute right-4 top-14">{stamp}</div>}
      {footer && <div className="mt-4 border-t border-dashed border-ink/25 pt-3">{footer}</div>}
    </div>
  );
}

export function Stamp({ children, tone = "ok" }: { children: ReactNode; tone?: "ok" | "bad" | "warn" }) {
  const color = tone === "ok" ? "var(--color-ink)" : tone === "bad" ? "var(--color-stamp)" : "var(--color-warn)";
  return (
    <span className="stamp stamp-land inline-block text-[22px] leading-tight" style={{ color }}>
      {children}
    </span>
  );
}
