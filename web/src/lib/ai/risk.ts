import { Schema } from "firebase/ai";
import { hybridModel, InferenceMode, runRules, runStructured, type Engine } from "./hybrid";
import type { KnownMerchant, LedgerEntry } from "../db";
import type { RiskLevel } from "../voucher";

export interface RiskSignal {
  kind: "amount" | "velocity" | "lookalike" | "new_payee" | "scam_cue" | "cap";
  level: RiskLevel;
  message: string;
  suggestion?: string;
}

export interface RiskReport {
  level: RiskLevel;
  signals: RiskSignal[];
  engine: Engine; // engine used for the language check; numeric checks are always local rules
  ms: number;
}

export interface RiskInput {
  amountPaise: number;
  payee: string;
  text: string; // raw note / transcript
  history: LedgerEntry[];
  merchants: KnownMerchant[];
  maxVoucherPaise: number;
  dailyCapPaise: number;
  amountMultiplier: number;
}

// ---------------------------------------------------------------------------
// The pre-approval gate is STRICTLY on-device: personal spending history never
// leaves the phone. The language model runs in ONLY_ON_DEVICE mode, so the SDK
// can never route this prompt to the cloud. If no local model exists, we fall
// back to local keyword rules, never to the cloud.
// ---------------------------------------------------------------------------

const cueSchema = Schema.object({
  properties: {
    pressure: Schema.enumString({ enum: ["none", "some", "strong"] }),
    cues: Schema.array({ items: Schema.string(), description: "Short phrases describing scam or coercion cues found" }),
  },
});

const CUE_SYSTEM = `You check a payment note written by a buyer in India (English or Hinglish) for scam or coercion cues
before they approve an offline payment. Cues include: urgency or threats ("jaldi", "abhi", "warna", "police", "account block"),
KYC/refund/lottery/prize/cashback bait, someone on a call asking to pay, requests to pay a stranger to "receive" money,
OTP/PIN sharing, or pressure from a third party. Ordinary shopping notes like "2 milk 1 bread" have pressure "none".
Return only JSON.`;

let cueModel: ReturnType<typeof hybridModel> | null = null;
const getCueModel = () =>
  (cueModel ??= hybridModel({
    mode: InferenceMode.ONLY_ON_DEVICE,
    system: CUE_SYSTEM,
    schema: cueSchema,
    cloudModel: "unused-only-on-device",
  }));

const SCAM_WORDS = [
  "kyc", "refund", "lottery", "prize", "inaam", "cashback", "otp", "pin", "police", "block", "blocked", "urgent",
  "jaldi", "turant", "warna", "fine", "penalty", "customer care", "army", "receive money", "paise milenge",
];

export async function assessRisk(input: RiskInput): Promise<RiskReport> {
  const signals = numericSignals(input);

  let engine: Engine = "rules";
  let ms = 0;
  const trimmed = input.text.trim();
  if (trimmed) {
    try {
      const r = await runStructured<{ pressure: "none" | "some" | "strong"; cues: string[] }>(
        "risk",
        getCueModel(),
        `Payment note: "${trimmed}"\nPayee: "${input.payee}"`,
      );
      engine = r.engine;
      ms = r.ms;
      if (r.data.pressure !== "none") {
        signals.push({
          kind: "scam_cue",
          level: r.data.pressure === "strong" ? "H" : "M",
          message: r.data.cues?.length ? `Pressure cues: ${r.data.cues.slice(0, 3).join(", ")}` : "Note reads like pressure to pay",
        });
      }
    } catch {
      const r = runRules("risk", () => SCAM_WORDS.filter((w) => trimmed.toLowerCase().includes(w)), "keyword fallback");
      engine = "rules";
      ms = r.ms;
      if (r.data.length) {
        signals.push({
          kind: "scam_cue",
          level: r.data.length > 1 ? "H" : "M",
          message: `Pressure words: ${r.data.slice(0, 3).join(", ")}`,
        });
      }
    }
  }

  const level: RiskLevel = signals.some((s) => s.level === "H") ? "H" : signals.some((s) => s.level === "M") ? "M" : "L";
  return { level, signals, engine, ms };
}

export function numericSignals(input: RiskInput): RiskSignal[] {
  const out: RiskSignal[] = [];
  const now = Date.now();
  const sent = input.history.filter((h) => h.direction === "sent");

  if (input.amountPaise > input.maxVoucherPaise) {
    out.push({ kind: "cap", level: "H", message: `Above the ₹${input.maxVoucherPaise / 100} offline voucher limit` });
  }
  const today = sent.filter((h) => now - h.createdAt < 24 * 3600_000).reduce((s, h) => s + h.payload.amt, 0);
  if (today + input.amountPaise > input.dailyCapPaise) {
    out.push({ kind: "cap", level: "H", message: `Would exceed today's ₹${input.dailyCapPaise / 100} offline cap` });
  }

  const amounts = sent.map((h) => h.payload.amt).sort((a, b) => a - b);
  if (amounts.length >= 3) {
    const median = amounts[Math.floor(amounts.length / 2)];
    if (input.amountPaise > median * input.amountMultiplier) {
      out.push({
        kind: "amount",
        level: input.amountPaise > median * input.amountMultiplier * 2 ? "H" : "M",
        message: `${(input.amountPaise / median).toFixed(1)}× your usual offline payment`,
      });
    }
  }

  const lastTen = sent.filter((h) => now - h.createdAt < 10 * 60_000);
  if (lastTen.length >= 4) {
    out.push({ kind: "velocity", level: "M", message: `${lastTen.length} payments in the last 10 minutes` });
  }

  const payee = input.payee.trim();
  if (payee) {
    const exact = input.merchants.find((m) => m.name.trim().toLowerCase() === payee.toLowerCase());
    if (!exact) {
      const near = input.merchants.find(
        (m) => norm(m.name) === norm(payee) || similarity(norm(m.name), norm(payee)) >= 0.8,
      );
      if (near) {
        out.push({
          kind: "lookalike",
          level: "H",
          message: `"${payee}" looks like "${near.name}" but isn't the same`,
          suggestion: near.name,
        });
      } else if (input.merchants.length > 0) {
        out.push({ kind: "new_payee", level: "L", message: "First payment to this payee" });
      }
    }
  }
  return out;
}

// Normalise common spoofing tricks: homoglyphs, doubled letters, punctuation.
export function norm(s: string) {
  return s
    .toLowerCase()
    .replace(/[0]/g, "o")
    .replace(/[1|!]/g, "l")
    .replace(/rn/g, "m")
    .replace(/vv/g, "w")
    .replace(/[^a-z]/g, "")
    .replace(/(.)\1+/g, "$1");
}

export function similarity(a: string, b: string) {
  if (!a || !b) return 0;
  const d = levenshtein(a, b);
  return 1 - d / Math.max(a.length, b.length);
}

function levenshtein(a: string, b: string) {
  const dp = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    let prev = dp[0];
    dp[0] = i;
    for (let j = 1; j <= b.length; j++) {
      const tmp = dp[j];
      dp[j] = Math.min(dp[j] + 1, dp[j - 1] + 1, prev + (a[i - 1] === b[j - 1] ? 0 : 1));
      prev = tmp;
    }
  }
  return dp[b.length];
}

export const riskModel = getCueModel;
