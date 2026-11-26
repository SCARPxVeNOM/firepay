import { CloudUpload, CheckCheck, Clock } from "lucide-react";
import { useAIEvents, useLedger } from "../lib/hooks";
import { rupees } from "../lib/voucher";
import { EngineChip } from "../components/EngineChip";
import type { LedgerEntry } from "../lib/db";

const TASK_LABEL = {
  parse: "Read bill text",
  risk: "Safety check",
  receipt: "Read bill photo",
  reconcile: "Reconcile khata",
};

function StatusIcon({ s }: { s: LedgerEntry["status"] }) {
  if (s === "pending") return <Clock size={16} className="text-warn" aria-label="Waiting to sync" />;
  if (s === "synced") return <CloudUpload size={16} className="text-ok" aria-label="Synced" />;
  return <CheckCheck size={16} className="text-ok" aria-label="Settled" />;
}

export function Khata() {
  const rows = useLedger();
  const events = useAIEvents();
  const sent = rows.filter((r) => r.direction === "sent");
  const received = rows.filter((r) => r.direction === "received");
  const pending = rows.filter((r) => r.status === "pending").length;

  return (
    <div className="grid gap-8 lg:grid-cols-[1fr_360px]">
      <section>
        <h2 className="display text-[30px] text-ink">Khata on this device</h2>
        <p className="mt-1 text-muted">
          {pending ? `${pending} voucher${pending > 1 ? "s" : ""} waiting for signal to sync.` : "Everything on this device is synced."}
        </p>

        {rows.length === 0 && <p className="mt-6 text-[18px]">No vouchers yet. Make one from the Pay tab, or scan one in Collect.</p>}

        {[
          { title: "Received", list: received, sign: "+" },
          { title: "Paid", list: sent, sign: "−" },
        ].map(
          ({ title, list, sign }) =>
            list.length > 0 && (
              <div key={title} className="mt-6">
                <h3 className="text-[19px] font-bold">
                  {title}{" "}
                  <span className="font-normal text-muted tabular-nums">{rupees(list.reduce((s, r) => s + r.payload.amt, 0))}</span>
                </h3>
                <ul className="mt-2 divide-y divide-rule border-y border-rule">
                  {list.map((r) => (
                    <li key={r.id} className="grid grid-cols-[auto_1fr_auto] items-center gap-3 py-2.5">
                      <StatusIcon s={r.status} />
                      <div className="min-w-0">
                        <p className="truncate font-medium">
                          {r.direction === "sent" ? r.payload.payee.name : r.payload.payer.name}
                          {r.risk && r.risk.level !== "L" && (
                            <span className="ml-2 text-[13px] font-bold text-stamp">{r.risk.level === "H" ? "high risk" : "check"}</span>
                          )}
                        </p>
                        <p className="truncate text-[14px] text-muted">
                          {new Date(r.payload.ts).toLocaleString("en-IN", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" })}
                          {r.payload.note && `, ${r.payload.note}`}
                        </p>
                      </div>
                      <span className="amount text-[26px] text-ink">
                        {sign}
                        {rupees(r.payload.amt)}
                      </span>
                    </li>
                  ))}
                </ul>
              </div>
            ),
        )}
      </section>

      <aside>
        <h3 className="text-[19px] font-bold">Where the AI ran</h3>
        <p className="text-[15px] text-muted">Every AI step in this session, newest first.</p>
        {events.length === 0 ? (
          <p className="mt-3 text-[15px]">Nothing yet.</p>
        ) : (
          <ul className="mt-3 space-y-2">
            {events.map((e) => (
              <li key={e.id} className="flex flex-wrap items-center justify-between gap-2 border-b border-rule pb-2">
                <span className={e.ok ? "" : "text-stamp"}>
                  {TASK_LABEL[e.task]}
                  {!e.ok && " (failed)"}
                </span>
                <EngineChip engine={e.engine} ms={e.ms} />
              </li>
            ))}
          </ul>
        )}
      </aside>
    </div>
  );
}
