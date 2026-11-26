import { useState } from "react";
import { createProfile, type Profile } from "../lib/account";
import { isValidUpi } from "../lib/upi";
import { useOnline } from "../lib/hooks";

export function Onboarding({ onDone }: { onDone: (p: Profile) => void }) {
  const online = useOnline();
  const [name, setName] = useState("");
  const [upi, setUpi] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const upiOk = isValidUpi(upi);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setErr(null);
    try {
      onDone(await createProfile(name, upi));
    } catch (e) {
      setErr(`Setup failed: ${(e as Error).message}`);
      setBusy(false);
    }
  }

  return (
    <main className="mx-auto flex min-h-dvh max-w-[440px] flex-col justify-center px-5 py-10">
      <h1 className="display text-[64px] text-ink">FirePay</h1>
      <p className="mt-3 text-[19px] leading-snug">
        Pay at the kirana even when there's no signal. You hand over a signed voucher now and settle it over UPI when
        you're back online.
      </p>

      <form onSubmit={submit} className="mt-8 space-y-4">
        <label className="block">
          <span className="mb-1 block font-medium">Your name</span>
          <input className="field" value={name} onChange={(e) => setName(e.target.value)} required maxLength={60} autoComplete="name" />
        </label>
        <label className="block">
          <span className="mb-1 block font-medium">Your UPI ID</span>
          <input
            className="field"
            value={upi}
            onChange={(e) => setUpi(e.target.value)}
            placeholder="name@okbank"
            required
            inputMode="email"
            autoCapitalize="none"
          />
          <span className="mt-1 block text-[14px] text-muted">
            Shopkeepers get paid at this ID when your vouchers are settled. FirePay never moves money itself.
          </span>
        </label>

        {err && <p className="text-stamp">{err}</p>}
        <button className="btn w-full" disabled={busy || !online || !name.trim() || !upiOk}>
          {busy ? "Creating your signing key…" : "Set up this device"}
        </button>
        {!online && <p className="text-[15px] text-stamp">First-time setup needs internet once. After that FirePay works offline.</p>}
        <p className="text-[14px] text-muted">
          This creates a signing key that stays on this device. Only its public half is shared, so shops can check your
          vouchers are genuine.
        </p>
      </form>
    </main>
  );
}
