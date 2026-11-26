import { Schema } from "firebase/ai";
import { hybridModel, InferenceMode, runRules, runStructured, type Engine } from "./hybrid";
import { rc } from "../firebase";

export interface ParsedBill {
  amount: number; // rupees
  payee: string;
  items: { name: string; qty: number }[];
  note: string;
  splitWith: string[];
}

const schema = Schema.object({
  properties: {
    amount: Schema.number({ description: "Total amount in rupees" }),
    payee: Schema.string({ description: "Shop or person being paid" }),
    items: Schema.array({
      items: Schema.object({ properties: { name: Schema.string(), qty: Schema.number() } }),
    }),
    note: Schema.string({ description: "Short English note for the voucher" }),
    splitWith: Schema.array({ items: Schema.string(), description: "Friends to split the bill with, if any" }),
  },
});

const SYSTEM = `You turn quick spoken or typed payment notes from India into a payment voucher.
Input is often Hinglish (Hindi words in Latin script mixed with English) and may contain number words.
Rules:
- amount: the total in rupees as a number. "dedh sau" = 150, "dhai sau" = 250, "paanch sau" = 500, "hazaar" = 1000, "180 rs" = 180.
- payee: the shop or person receiving money, in Title Case, e.g. "Ramesh Kirana". Empty string if not mentioned.
- items: each item with quantity. "2 doodh" -> {"name":"Milk","qty":2}. Translate Hindi item names to English (doodh=Milk, anda=Egg, chai=Tea, sabzi=Vegetables, aata=Flour, chawal=Rice).
- note: a short English summary like "2 Milk, 1 Bread".
- splitWith: names of friends if the user asks to split (e.g. "split with Rahul and Priya"), else [].
Never invent an amount. Return only JSON.`;

let model: ReturnType<typeof hybridModel> | null = null;
function getModel() {
  model ??= hybridModel({
    // On-device first (free, private, offline); cloud fallback so older phones still work.
    mode: InferenceMode.PREFER_ON_DEVICE,
    system: SYSTEM,
    schema,
    cloudModel: rc.str("cloud_parse_model"),
  });
  return model;
}

export const parserModel = getModel;

export async function parseBill(text: string): Promise<{ bill: ParsedBill; engine: Engine; ms: number }> {
  try {
    const { data, engine, ms } = await runStructured<ParsedBill>("parse", getModel(), text);
    return { bill: normalise(data, text), engine, ms };
  } catch {
    // No on-device model AND no network: deterministic parser keeps the app usable.
    const { data, engine, ms } = runRules("parse", () => ruleParse(text), "offline fallback");
    return { bill: data, engine, ms };
  }
}

function normalise(b: Partial<ParsedBill>, raw: string): ParsedBill {
  const fallback = ruleParse(raw);
  return {
    amount: typeof b.amount === "number" && b.amount > 0 ? b.amount : fallback.amount,
    payee: (b.payee || fallback.payee).trim(),
    items: Array.isArray(b.items) ? b.items.filter((i) => i?.name) : fallback.items,
    note: (b.note || fallback.note).trim(),
    splitWith: Array.isArray(b.splitWith) ? b.splitWith : [],
  };
}

// ---------------- deterministic fallback ----------------

const HINDI_NUM: Record<string, number> = {
  sau: 100, hazaar: 1000, hazar: 1000, dedh: 1.5, dhai: 2.5, paanch: 5, panch: 5, do: 2, teen: 3, char: 4, chaar: 4,
  ek: 1, das: 10, bees: 20, pachas: 50, pachaas: 50,
};
const ITEM_EN: Record<string, string> = {
  doodh: "Milk", dudh: "Milk", anda: "Egg", ande: "Eggs", chai: "Tea", sabzi: "Vegetables", aata: "Flour",
  atta: "Flour", chawal: "Rice", bread: "Bread", milk: "Milk", pav: "Pav", samosa: "Samosa",
};

export function ruleParse(text: string): ParsedBill {
  const t = text.replace(/,/g, " ").replace(/\s+/g, " ").trim();
  let amount = 0;
  const m = t.match(/(?:₹|rs\.?|inr)\s*(\d+(?:\.\d+)?)|(\d+(?:\.\d+)?)\s*(?:₹|rs\.?|rupees?|rupaye|rupay)/i);
  if (m) amount = parseFloat(m[1] ?? m[2]);
  if (!amount) {
    const words = t.toLowerCase().split(" ");
    for (let i = 0; i < words.length; i++) {
      if (words[i] === "sau" || words[i].startsWith("hazar")) {
        const mult = HINDI_NUM[words[i]] ?? 1000;
        const prev = HINDI_NUM[words[i - 1]] ?? parseFloat(words[i - 1]) ?? 1;
        amount = (isNaN(prev) ? 1 : prev) * mult;
        break;
      }
    }
  }
  if (!amount) {
    const firstNum = t.match(/\b(\d{2,6})\b/);
    if (firstNum) amount = parseFloat(firstNum[1]);
  }

  const payeeMatch = t.match(
    /(?:to|ko|at)\s+([A-Za-z]+(?:\s+[A-Za-z]+)?)|([A-Z][a-z]+\s+(?:Kirana|Store|Stores|Mart|Dairy|Bakery|Tea|Chai|Medical|Auto|General))/,
  );
  const payee = titleCase((payeeMatch?.[1] ?? payeeMatch?.[2] ?? "").trim());

  const items: ParsedBill["items"] = [];
  for (const im of t.matchAll(/\b(\d{1,2})\s+([A-Za-z]+)/g)) {
    const name = ITEM_EN[im[2].toLowerCase()];
    if (name) items.push({ name, qty: parseInt(im[1]) });
  }
  const split = t.match(/split.*?with\s+(.+)$/i);
  const splitWith = split ? split[1].split(/\s+(?:and|aur|&)\s+|\s*,\s*/i).map(titleCase).filter(Boolean) : [];

  return {
    amount,
    payee,
    items,
    note: items.length ? items.map((i) => `${i.qty} ${i.name}`).join(", ") : "",
    splitWith,
  };
}

const titleCase = (s: string) => s.replace(/\w\S*/g, (w) => w[0].toUpperCase() + w.slice(1).toLowerCase());
