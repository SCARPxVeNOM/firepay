// Interop between the web app's WebCrypto vouchers and the Android app.
//   node web-vector.mjs                 prints a voucher signed exactly like web/src/lib/voucher.ts (web-voucher.txt)
//   node web-vector.mjs --verify FILE   verifies an Android-signed voucher the way the web app's decodeVoucher does
const { subtle } = globalThis.crypto;
const b64url = (buf) => Buffer.from(buf).toString("base64url");
const unb64url = (s) => new Uint8Array(Buffer.from(s, "base64url"));
const ALG = { name: "ECDSA", namedCurve: "P-256" };
const SIGN = { name: "ECDSA", hash: "SHA-256" };

if (process.argv[2] === "--verify") {
  const { readFileSync } = await import("node:fs");
  const [prefix, bodyB64, sig] = readFileSync(process.argv[3], "utf8").trim().split(".");
  const body = new TextDecoder().decode(unb64url(bodyB64));
  const payload = JSON.parse(body);
  const key = await subtle.importKey("raw", unb64url(payload.payer.key), ALG, true, ["verify"]);
  const ok = prefix === "FPV1" && (await subtle.verify(SIGN, key, unb64url(sig), new TextEncoder().encode(body)));
  console.log(ok ? `verified: ${payload.amt} paise to ${payload.payee.name}, note "${payload.note}"` : "SIGNATURE FAILED");
  process.exit(ok ? 0 : 1);
}

const keys = await subtle.generateKey(ALG, true, ["sign", "verify"]);
const payload = {
  v: 1, id: "webVector01", ts: 1764150000000, seq: 7, dev: "web12345",
  payer: { uid: "webBuyer", name: "Asha", upi: "asha@okaxis", key: b64url(await subtle.exportKey("raw", keys.publicKey)) },
  payee: { name: "Ramesh Kirana", upi: "ramesh@okaxis" },
  amt: 18050, cur: "INR",
  items: [{ n: "Milk", q: 2 }, { n: "Atta", q: 0.5, p: 2500 }],
  note: "2 दूध, ₹180.50", risk: "L",
};
const body = JSON.stringify(payload);
const sig = b64url(await subtle.sign(SIGN, keys.privateKey, new TextEncoder().encode(body)));
process.stdout.write(`FPV1.${b64url(new TextEncoder().encode(body))}.${sig}`);
