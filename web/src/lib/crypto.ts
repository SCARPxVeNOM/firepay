// ECDSA P-256 signing for offline vouchers.
// Signatures are raw r||s (IEEE P1363, 64 bytes), which is what WebCrypto
// produces; the Android app converts to/from DER on its side.

const ALG = { name: "ECDSA", namedCurve: "P-256" } as const;
const SIGN_ALG = { name: "ECDSA", hash: "SHA-256" } as const;

export function b64urlEncode(bytes: ArrayBuffer | Uint8Array): string {
  const u8 = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  let bin = "";
  for (const b of u8) bin += String.fromCharCode(b);
  return btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function b64urlDecode(s: string): Uint8Array<ArrayBuffer> {
  const pad = s.length % 4 === 0 ? "" : "=".repeat(4 - (s.length % 4));
  const bin = atob(s.replace(/-/g, "+").replace(/_/g, "/") + pad);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

export function utf8(s: string): Uint8Array<ArrayBuffer> {
  return new TextEncoder().encode(s) as Uint8Array<ArrayBuffer>;
}

export async function generateKeyPair(): Promise<CryptoKeyPair> {
  // Private key is non-extractable: it can sign, but can never leave this browser.
  return crypto.subtle.generateKey(ALG, false, ["sign", "verify"]);
}

/** Uncompressed EC point (65 bytes), base64url. */
export async function exportPublicKey(key: CryptoKey): Promise<string> {
  return b64urlEncode(await crypto.subtle.exportKey("raw", key));
}

export async function importPublicKey(raw: string): Promise<CryptoKey> {
  return crypto.subtle.importKey("raw", b64urlDecode(raw), ALG, true, ["verify"]);
}

export async function sign(privateKey: CryptoKey, message: string): Promise<string> {
  return b64urlEncode(await crypto.subtle.sign(SIGN_ALG, privateKey, utf8(message)));
}

export async function verify(publicKeyRaw: string, message: string, signature: string): Promise<boolean> {
  try {
    const key = await importPublicKey(publicKeyRaw);
    return await crypto.subtle.verify(SIGN_ALG, key, b64urlDecode(signature), utf8(message));
  } catch {
    return false;
  }
}

export async function sha256(message: string): Promise<string> {
  return b64urlEncode(await crypto.subtle.digest("SHA-256", utf8(message)));
}

export function randomId(bytes = 12): string {
  return b64urlEncode(crypto.getRandomValues(new Uint8Array(bytes)));
}
