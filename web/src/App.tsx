import { useCallback, useEffect, useState } from "react";
import { BrowserRouter, NavLink, Navigate, Route, Routes } from "react-router-dom";
import { BookOpen, HandCoins, QrCode, ScanLine, Store } from "lucide-react";
import { loadProfile, type Profile } from "./lib/account";
import { ProfileContext, useOnline } from "./lib/hooks";
import { syncLedger } from "./lib/sync";
import { StatusBar } from "./components/StatusBar";
import { Onboarding } from "./screens/Onboarding";
import { Pay } from "./screens/Pay";
import { Collect } from "./screens/Collect";
import { Khata } from "./screens/Khata";
import { Settle } from "./screens/Settle";
import { Dashboard } from "./screens/Dashboard";

const TABS = [
  { to: "/pay", label: "Pay", Icon: QrCode },
  { to: "/collect", label: "Collect", Icon: ScanLine },
  { to: "/khata", label: "Khata", Icon: BookOpen },
  { to: "/settle", label: "Settle", Icon: HandCoins },
  { to: "/shop", label: "Shop", Icon: Store },
];

function AutoSync({ profile }: { profile: Profile }) {
  const online = useOnline();
  useEffect(() => {
    if (!online) return;
    const run = () => syncLedger(profile).catch(() => {});
    run();
    const t = setInterval(run, 15_000);
    return () => clearInterval(t);
  }, [online, profile]);
  return null;
}

export default function App() {
  const [profile, setProfile] = useState<Profile | null | undefined>(undefined);
  useEffect(() => {
    loadProfile().then(setProfile);
  }, []);
  const onCreated = useCallback((p: Profile) => setProfile(p), []);

  if (profile === undefined) return null;
  if (profile === null) return <Onboarding onDone={onCreated} />;

  return (
    <ProfileContext.Provider value={profile}>
      <BrowserRouter>
        <AutoSync profile={profile} />
        <div className="mx-auto flex min-h-dvh max-w-[1100px] flex-col">
          <header className="flex flex-wrap items-end justify-between gap-3 px-4 pt-4 pb-3 sm:px-6">
            <div>
              <h1 className="display text-[34px] text-ink">FirePay</h1>
              <p className="text-[14px] text-muted">
                {profile.name}, {profile.upi}
              </p>
            </div>
            <StatusBar />
          </header>

          <nav aria-label="Main" className="sticky top-0 z-10 border-y border-rule bg-ground/95 backdrop-blur">
            <ul className="flex px-2 sm:px-4">
              {TABS.map(({ to, label, Icon }) => (
                <li key={to} className="flex-1 sm:flex-none">
                  <NavLink
                    to={to}
                    className={({ isActive }) =>
                      `flex flex-col items-center gap-0.5 px-3 py-2 text-[14px] font-medium sm:flex-row sm:gap-2 sm:px-4 sm:text-[16px] ${
                        isActive ? "text-ink shadow-[inset_0_-3px_0_var(--color-ink)]" : "text-muted hover:text-ink"
                      }`
                    }
                  >
                    <Icon size={19} aria-hidden />
                    {label}
                  </NavLink>
                </li>
              ))}
            </ul>
          </nav>

          <main className="flex-1 px-4 py-5 sm:px-6">
            <Routes>
              <Route path="/pay" element={<Pay />} />
              <Route path="/collect" element={<Collect />} />
              <Route path="/khata" element={<Khata />} />
              <Route path="/settle" element={<Settle />} />
              <Route path="/shop" element={<Dashboard />} />
              <Route path="*" element={<Navigate to="/pay" replace />} />
            </Routes>
          </main>
        </div>
      </BrowserRouter>
    </ProfileContext.Provider>
  );
}
