import {
  getGenerativeModel,
  InferenceMode,
  type GenerateContentResult,
  type GenerativeModel,
  type HybridParams,
} from "firebase/ai";
import { ai } from "../firebase";

/** Where a piece of work actually ran. "rules" = deterministic local code, no model. */
export type Engine = "on_device" | "in_cloud" | "rules";

export type Task = "parse" | "risk" | "receipt" | "reconcile";

export interface AIEvent {
  id: number;
  task: Task;
  engine: Engine;
  ms: number;
  at: number;
  ok: boolean;
  detail?: string;
}

// ---------- activity log (drives the "On-device · 212 ms" badges) ----------

const events: AIEvent[] = [];
export const aiEvents = new EventTarget();
let nextId = 1;

export function recordEvent(e: Omit<AIEvent, "id" | "at">): AIEvent {
  const ev = { ...e, id: nextId++, at: Date.now() };
  events.unshift(ev);
  events.length = Math.min(events.length, 50);
  aiEvents.dispatchEvent(new Event("change"));
  return ev;
}

export const recentEvents = () => events.slice();

// ---------- on-device model status ----------

export type DeviceAvailability = "unsupported" | "unavailable" | "downloadable" | "downloading" | "available";

interface LanguageModelStatic {
  availability(opts?: unknown): Promise<"unavailable" | "downloadable" | "downloading" | "available">;
}

export async function deviceAvailability(): Promise<DeviceAvailability> {
  const LM = (globalThis as unknown as { LanguageModel?: LanguageModelStatic }).LanguageModel;
  if (!LM) return "unsupported";
  try {
    return await LM.availability({
      expectedInputs: [{ type: "text", languages: ["en"] }],
      expectedOutputs: [{ type: "text", languages: ["en"] }],
    });
  } catch {
    return "unavailable";
  }
}

// ---------- model factory ----------

const EN_TEXT = {
  expectedInputs: [{ type: "text" as const, languages: ["en"] }],
  expectedOutputs: [{ type: "text" as const, languages: ["en"] }],
};

export function hybridModel(opts: {
  mode: HybridParams["mode"];
  system: string;
  schema: object;
  cloudModel: string;
  image?: boolean;
}): GenerativeModel {
  return getGenerativeModel(ai, {
    mode: opts.mode,
    inCloudParams: {
      model: opts.cloudModel,
      systemInstruction: opts.system,
      generationConfig: { responseMimeType: "application/json", responseSchema: opts.schema as never, temperature: 0.1 },
    },
    onDeviceParams: {
      createOptions: {
        ...(opts.image
          ? { expectedInputs: [...EN_TEXT.expectedInputs, { type: "image" as const }], expectedOutputs: EN_TEXT.expectedOutputs }
          : EN_TEXT),
        initialPrompts: [{ role: "system", content: [{ type: "text", value: opts.system }] }],
      },
      promptOptions: { responseConstraint: opts.schema },
    },
  });
}

export { InferenceMode };

/** How long the configured cloud model gets before the lighter fallback model takes over. */
const PRIMARY_TIMEOUT_MS = 25_000;

/**
 * Run a structured-output request, timing it and recording which engine served it.
 * The SDK reports `inferenceSource` on every hybrid response. With `fallback`, a failed or
 * slow primary call (e.g. "model is experiencing high demand") is retried once on that model.
 */
export async function runStructured<T>(
  task: Task,
  model: GenerativeModel,
  request: Parameters<GenerativeModel["generateContent"]>[0],
  fallback?: () => GenerativeModel,
): Promise<{ data: T; engine: Engine; ms: number }> {
  const t0 = performance.now();
  try {
    let res: GenerateContentResult;
    let detail: string | undefined;
    try {
      res = await model.generateContent(request, fallback ? { timeout: PRIMARY_TIMEOUT_MS } : undefined);
    } catch (e) {
      if (!fallback || !navigator.onLine) throw e;
      const backup = fallback();
      res = await backup.generateContent(request);
      detail = `${backup.model.replace(/^.*\//, "")} after ${model.model.replace(/^.*\//, "")} failed: ${String(e).slice(0, 80)}`;
    }
    const ms = Math.round(performance.now() - t0);
    const engine: Engine = res.response.inferenceSource === "on_device" ? "on_device" : "in_cloud";
    const data = JSON.parse(stripFences(res.response.text())) as T;
    recordEvent({ task, engine, ms, ok: true, detail });
    return { data, engine, ms };
  } catch (e) {
    recordEvent({ task, engine: "in_cloud", ms: Math.round(performance.now() - t0), ok: false, detail: String(e) });
    throw e;
  }
}

function stripFences(s: string) {
  return s.trim().replace(/^```(?:json)?\s*/i, "").replace(/```$/, "");
}

/** Time a deterministic local step so it shows up in the same activity log. */
export function runRules<T>(task: Task, fn: () => T, detail?: string): { data: T; engine: Engine; ms: number } {
  const t0 = performance.now();
  const data = fn();
  const ms = Math.max(1, Math.round(performance.now() - t0));
  recordEvent({ task, engine: "rules", ms, ok: true, detail });
  return { data, engine: "rules", ms };
}
