// Standard UPI deep links (NPCI "upi://pay" intent). FirePay never moves money itself:
// settlement always happens in the user's own UPI app.

export interface UpiPayee {
  upi: string;
  name: string;
}

export function buildUpiLink(p: { upi: string; name: string; amountPaise: number; note: string; ref?: string }) {
  const q = new URLSearchParams({
    pa: p.upi,
    pn: p.name,
    am: (p.amountPaise / 100).toFixed(2),
    cu: "INR",
    tn: p.note.slice(0, 50),
  });
  if (p.ref) q.set("tr", p.ref);
  return `upi://pay?${q.toString().replace(/\+/g, "%20")}`;
}

/** Parse a shop's existing UPI QR sticker (works offline: it's just text). */
export function parseUpiQr(text: string): UpiPayee | null {
  if (!/^upi:\/\/pay\?/i.test(text.trim())) return null;
  const q = new URLSearchParams(text.trim().replace(/^upi:\/\/pay\?/i, ""));
  const upi = q.get("pa");
  if (!upi) return null;
  return { upi: upi.toLowerCase(), name: q.get("pn") || upi.split("@")[0] };
}

export const isValidUpi = (s: string) => /^[a-z0-9.\-_]{2,256}@[a-z][a-z0-9.\-]{1,63}$/i.test(s.trim());
