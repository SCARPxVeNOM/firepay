import { useState } from "react";
import { Cpu, Wifi, WifiOff } from "lucide-react";
import { deviceEvents, useDeviceAvailability, useOnline } from "../lib/hooks";
import { enableOnDevice } from "../lib/ai/device";

export function StatusBar() {
  const online = useOnline();
  const avail = useDeviceAvailability();
  const [progress, setProgress] = useState<number | null>(null);
  const [err, setErr] = useState<string | null>(null);

  async function enable() {
    setErr(null);
    setProgress(0);
    try {
      await enableOnDevice((p) => setProgress(p));
    } catch (e) {
      setErr(String((e as Error).message ?? e).slice(0, 140));
    } finally {
      setProgress(null);
      deviceEvents.dispatchEvent(new Event("change"));
    }
  }

  const nano =
    avail === "available"
      ? { text: "Gemini Nano ready", tone: "var(--color-device)" }
      : avail === "downloading" || progress !== null
        ? { text: `Downloading Nano${progress ? ` ${Math.round(progress * 100)}%` : "…"}`, tone: "var(--color-warn)" }
        : avail === "downloadable"
          ? { text: "Nano not downloaded", tone: "var(--color-muted)" }
          : avail === "checking"
            ? { text: "Checking device…", tone: "var(--color-muted)" }
            : { text: "No on-device model: cloud fallback", tone: "var(--color-muted)" };

  return (
    <div className="space-y-1.5">
      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[14px]">
        <span className="inline-flex items-center gap-1.5 font-medium" style={{ color: online ? "var(--color-ok)" : "var(--color-stamp)" }}>
          {online ? <Wifi size={15} aria-hidden /> : <WifiOff size={15} aria-hidden />}
          {online ? "Online" : "Offline"}
        </span>
        <span className="inline-flex items-center gap-1.5 font-medium" style={{ color: nano.tone }}>
          <Cpu size={15} aria-hidden />
          {nano.text}
        </span>
        {avail === "downloadable" && progress === null && (
          <button onClick={enable} className="font-bold text-ink underline decoration-2 underline-offset-2">
            Enable on-device AI
          </button>
        )}
      </div>
      {err && <p className="text-[14px] text-stamp">{err}</p>}
    </div>
  );
}
