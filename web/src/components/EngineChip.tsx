import { Cloud, Cpu, ListChecks } from "lucide-react";
import type { Engine } from "../lib/ai/hybrid";

const LOOK: Record<Engine, { label: string; color: string; Icon: typeof Cpu }> = {
  on_device: { label: "On this device", color: "var(--color-device)", Icon: Cpu },
  in_cloud: { label: "In the cloud", color: "var(--color-cloud)", Icon: Cloud },
  rules: { label: "Local rules", color: "var(--color-rules)", Icon: ListChecks },
};

/** Shows where an AI step ran and how long it took. Shown next to every AI result. */
export function EngineChip({ engine, ms, className = "" }: { engine: Engine; ms?: number; className?: string }) {
  const { label, color, Icon } = LOOK[engine];
  return (
    <span
      className={`inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-[13px] font-medium whitespace-nowrap ${className}`}
      style={{ color, background: `color-mix(in srgb, ${color} 12%, white)` }}
      title={engine === "on_device" ? "Gemini Nano, running in this browser" : engine === "in_cloud" ? "Gemini via Firebase AI Logic" : "Deterministic code, no model"}
    >
      <Icon size={14} strokeWidth={2.25} aria-hidden />
      {label}
      {ms !== undefined && <span className="tabular-nums opacity-75">{ms} ms</span>}
    </span>
  );
}
