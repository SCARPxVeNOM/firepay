import { Schema } from "firebase/ai";
import { hybridModel, InferenceMode, runStructured, type Engine } from "./hybrid";
import { rc } from "../firebase";

export interface ReceiptRead {
  merchantName: string;
  lineItems: { name: string; qty: number; amount: number }[];
  total: number;
  legible: boolean;
}

export interface ReceiptCheck {
  read: ReceiptRead;
  match: boolean;
  differenceRupees: number;
  engine: Engine;
  ms: number;
}

const schema = Schema.object({
  properties: {
    merchantName: Schema.string(),
    lineItems: Schema.array({
      items: Schema.object({ properties: { name: Schema.string(), qty: Schema.number(), amount: Schema.number() } }),
    }),
    total: Schema.number({ description: "Grand total in rupees as written on the bill" }),
    legible: Schema.boolean({ description: "false if the total cannot be read with confidence" }),
  },
});

const SYSTEM = `You read photos of Indian shop bills, including messy handwritten kirana slips and printed receipts.
Extract each line item (translate Hindi item names to English), its quantity and line amount in rupees, the merchant name if visible,
and the grand total in rupees. If no total is written, add up the line amounts. Set legible=false if you cannot read the amounts.
Return only JSON.`;

let model: ReturnType<typeof hybridModel> | null = null;
const getModel = () =>
  (model ??= hybridModel({
    // Cloud first: handwriting needs the larger model. If signal drops mid-checkout,
    // the SDK falls back to the on-device multimodal model.
    mode: InferenceMode.PREFER_IN_CLOUD,
    system: SYSTEM,
    schema,
    cloudModel: rc.str("cloud_vision_model"),
    image: true,
  }));

let backup: ReturnType<typeof hybridModel> | null = null;
const getBackup = () =>
  (backup ??= hybridModel({
    mode: InferenceMode.ONLY_IN_CLOUD,
    system: SYSTEM,
    schema,
    cloudModel: rc.str("cloud_fallback_model"),
    image: true,
  }));

export async function checkReceipt(file: Blob, voucherRupees: number): Promise<ReceiptCheck> {
  const jpeg = await toJpeg(file);
  const { data, engine, ms } = await runStructured<ReceiptRead>("receipt", getModel(), [
    `Read this bill. The buyer is about to pay ₹${voucherRupees}.`,
    { type: "inlineData", inlineData: { data: jpeg, mimeType: "image/jpeg" } },
  ], getBackup);
  const total = Number(data.total) || 0;
  const differenceRupees = Math.round((voucherRupees - total) * 100) / 100;
  return { read: { ...data, total }, match: data.legible !== false && Math.abs(differenceRupees) <= 1, differenceRupees, engine, ms };
}

/** On-device models accept only JPEG/PNG; normalise and downscale every photo to a JPEG. */
async function toJpeg(file: Blob, maxSide = 1280): Promise<string> {
  const bmp = await createImageBitmap(file);
  const scale = Math.min(1, maxSide / Math.max(bmp.width, bmp.height));
  const canvas = new OffscreenCanvas(Math.round(bmp.width * scale), Math.round(bmp.height * scale));
  canvas.getContext("2d")!.drawImage(bmp, 0, 0, canvas.width, canvas.height);
  const blob = await canvas.convertToBlob({ type: "image/jpeg", quality: 0.85 });
  const buf = new Uint8Array(await blob.arrayBuffer());
  let bin = "";
  for (let i = 0; i < buf.length; i += 0x8000) bin += String.fromCharCode(...buf.subarray(i, i + 0x8000));
  return btoa(bin);
}

export const receiptModel = getModel;
