import { createContext, useContext, useEffect, useState, useSyncExternalStore } from "react";
import { allLedger, ledgerEvents, type LedgerEntry } from "./db";
import { aiEvents, recentEvents, deviceAvailability, type DeviceAvailability } from "./ai/hybrid";
import type { Profile } from "./account";

export function useOnline() {
  return useSyncExternalStore(
    (cb) => {
      addEventListener("online", cb);
      addEventListener("offline", cb);
      return () => {
        removeEventListener("online", cb);
        removeEventListener("offline", cb);
      };
    },
    () => navigator.onLine,
  );
}

export function useLedger(): LedgerEntry[] {
  const [rows, setRows] = useState<LedgerEntry[]>([]);
  useEffect(() => {
    const load = () => allLedger().then(setRows);
    load();
    ledgerEvents.addEventListener("change", load);
    return () => ledgerEvents.removeEventListener("change", load);
  }, []);
  return rows;
}

let eventsSnapshot = recentEvents();
aiEvents.addEventListener("change", () => (eventsSnapshot = recentEvents()));

export function useAIEvents() {
  return useSyncExternalStore(
    (cb) => {
      aiEvents.addEventListener("change", cb);
      return () => aiEvents.removeEventListener("change", cb);
    },
    () => eventsSnapshot,
  );
}

export function useDeviceAvailability(pollWhileDownloading = true) {
  const [state, setState] = useState<DeviceAvailability | "checking">("checking");
  useEffect(() => {
    let alive = true;
    let timer: number | undefined;
    const check = async () => {
      const a = await deviceAvailability();
      if (!alive) return;
      setState(a);
      if (pollWhileDownloading && a === "downloading") timer = window.setTimeout(check, 3000);
    };
    check();
    deviceEvents.addEventListener("change", check);
    return () => {
      alive = false;
      clearTimeout(timer);
      deviceEvents.removeEventListener("change", check);
    };
  }, [pollWhileDownloading]);
  return state;
}

export const deviceEvents = new EventTarget();

export const ProfileContext = createContext<Profile | null>(null);
export function useProfile(): Profile {
  const p = useContext(ProfileContext);
  if (!p) throw new Error("Profile missing");
  return p;
}
