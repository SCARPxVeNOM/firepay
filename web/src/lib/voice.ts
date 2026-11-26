// Web Speech API with Chrome's on-device recognition when available (processLocally),
// so voice billing also works with no signal on supported desktops.

interface SR extends EventTarget {
  lang: string;
  interimResults: boolean;
  continuous: boolean;
  processLocally?: boolean;
  start(): void;
  stop(): void;
  onresult: ((e: { results: ArrayLike<ArrayLike<{ transcript: string }> & { isFinal: boolean }> }) => void) | null;
  onerror: ((e: { error: string }) => void) | null;
  onend: (() => void) | null;
}
interface SRStatic {
  new (): SR;
  available?: (o: { langs: string[]; processLocally: boolean }) => Promise<string>;
  install?: (o: { langs: string[]; processLocally: boolean }) => Promise<boolean>;
}

const SRCtor = (globalThis as unknown as { SpeechRecognition?: SRStatic; webkitSpeechRecognition?: SRStatic })
  .SpeechRecognition ??
  (globalThis as unknown as { webkitSpeechRecognition?: SRStatic }).webkitSpeechRecognition;

export const voiceSupported = !!SRCtor;

const LANG = "en-IN";

export async function localVoiceStatus(): Promise<"available" | "downloadable" | "unavailable"> {
  if (!SRCtor?.available) return "unavailable";
  try {
    const s = await SRCtor.available({ langs: [LANG], processLocally: true });
    return s === "available" ? "available" : s === "downloadable" || s === "downloading" ? "downloadable" : "unavailable";
  } catch {
    return "unavailable";
  }
}

export function listen(opts: {
  onText: (text: string, final: boolean) => void;
  onEnd: (error?: string) => void;
}): { stop: () => void; local: Promise<boolean> } {
  if (!SRCtor) {
    opts.onEnd("Voice input isn't supported in this browser");
    return { stop: () => {}, local: Promise.resolve(false) };
  }
  const rec = new SRCtor();
  rec.lang = LANG;
  rec.interimResults = true;
  rec.continuous = false;

  const local = (async () => {
    const s = await localVoiceStatus();
    if (s === "available" && "processLocally" in rec) {
      rec.processLocally = true;
      return true;
    }
    if (s === "downloadable") SRCtor.install?.({ langs: [LANG], processLocally: true }).catch(() => {});
    return false;
  })();

  rec.onresult = (e) => {
    let text = "";
    let final = false;
    for (let i = 0; i < e.results.length; i++) {
      text += e.results[i][0].transcript;
      final = e.results[i].isFinal;
    }
    opts.onText(text, final);
  };
  rec.onerror = (e) =>
    opts.onEnd(
      e.error === "network"
        ? "Voice needs internet on this device. Type the bill instead."
        : e.error === "not-allowed"
          ? "Microphone blocked. Allow it in the address bar."
          : e.error === "no-speech"
            ? "Didn't catch that. Try again."
            : `Voice error: ${e.error}`,
    );
  rec.onend = () => opts.onEnd();
  local.finally(() => rec.start());
  return { stop: () => rec.stop(), local };
}
