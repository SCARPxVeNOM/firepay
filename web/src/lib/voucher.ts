import { b64urlDecode, b64urlEncode, sha256, sign, utf8, verify } from "./crypto";

export type RiskLevel = "L" | "M" | "H";

export interface VoucherItem {
  n: string; // name
  q: number; // quantity
  p?: number; // line amount in paise, if known
}

/** The signed body of an offline voucher. Amounts are integer paise. */
export interface VoucherPayload {
  v: 1;
  id: string;
  ts: number;
  seq: number; // payer's per-device monotonic counter
  dev: string; // payer device id
  payer: { uid: string; name: string; upi: string; key: string };
  payee: { name: string; upi?: string; uid?: string };
  amt: number;
  cur: "INR";
  items: VoucherItem[];
  note: string;
  risk: RiskLevel;
}

export interface SignedVoucher {
  payload: VoucherPayload;
  /** Exact JSON string that was signed. Verification runs over these bytes. */
  body: string;
  sig: string;
  /** Compact transport form for QR / paste: FPV1.<b64url(body)>.<sig> */
  code: string;
  hash: string;
}

const PREFIX = "FPV1";

export async function signVoucher(payload: VoucherPayload, privateKey: CryptoKey): Promise<SignedVoucher> {
  const body = JSON.stringify(payload);
  const sig = await sign(privateKey, body);
  const code = `${PREFIX}.${b64urlEncode(utf8(body))}.${sig}`;
  return { payload, body, sig, code, hash: await sha256(body) };
}

export type DecodeResult =
  | { ok: true; voucher: SignedVoucher }
  | { ok: false; reason: string };

/** Decode and cryptographically verify a voucher code. Works fully offline. */
export async function decodeVoucher(code: string): Promise<DecodeResult> {
  const parts = code.trim().split(".");
  if (parts.length !== 3 || parts[0] !== PREFIX) return { ok: false, reason: "Not a FirePay voucher" };
  let body: string;
  let payload: VoucherPayload;
  try {
    body = new TextDecoder().decode(b64urlDecode(parts[1]));
    payload = JSON.parse(body);
  } catch {
    return { ok: false, reason: "Voucher is corrupted" };
  }
  if (payload.v !== 1 || !payload.payer?.key || typeof payload.amt !== "number" || payload.amt <= 0) {
    return { ok: false, reason: "Voucher format is invalid" };
  }
  const valid = await verify(payload.payer.key, body, parts[2]);
  if (!valid) return { ok: false, reason: "Signature check failed — voucher was tampered with" };
  return { ok: true, voucher: { payload, body, sig: parts[2], code: code.trim(), hash: await sha256(body) } };
}

export const rupees = (paise: number) =>
  "₹" + (paise / 100).toLocaleString("en-IN", { minimumFractionDigits: paise % 100 ? 2 : 0, maximumFractionDigits: 2 });

export const toPaise = (rupeeAmount: number) => Math.round(rupeeAmount * 100);
