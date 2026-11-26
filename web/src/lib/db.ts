import { openDB, type DBSchema, type IDBPDatabase } from "idb";
import type { RiskLevel, VoucherPayload } from "./voucher";
import type { RiskReport } from "./ai/risk";

export type LedgerStatus = "pending" | "synced" | "settled";

/** A voucher as recorded on this device. The local ledger never leaves the device as a whole. */
export interface LedgerEntry {
  id: string;
  direction: "sent" | "received";
  code: string;
  hash: string;
  payload: VoucherPayload;
  status: LedgerStatus;
  createdAt: number;
  syncedAt?: number;
  /** Buyer side: the merchant account that claimed this voucher, once known. */
  merchantUid?: string;
  risk?: RiskReport;
  receiptCheck?: { total: number; match: boolean; source: string };
}

export interface KnownMerchant {
  name: string;
  upi?: string;
  uid?: string;
  lastSeen: number;
}

export interface Settlement {
  id: string;
  counterpartyName: string;
  counterpartyUpi: string;
  amount: number;
  voucherIds: string[];
  createdAt: number;
  status: "requested" | "paid";
}

interface FirePayDB extends DBSchema {
  ledger: { key: string; value: LedgerEntry; indexes: { byCreated: number } };
  merchants: { key: string; value: KnownMerchant };
  settlements: { key: string; value: Settlement };
  meta: { key: string; value: unknown };
}

let dbp: Promise<IDBPDatabase<FirePayDB>> | null = null;

export function db() {
  dbp ??= openDB<FirePayDB>("firepay", 1, {
    upgrade(d) {
      d.createObjectStore("ledger", { keyPath: "id" }).createIndex("byCreated", "createdAt");
      d.createObjectStore("merchants", { keyPath: "name" });
      d.createObjectStore("settlements", { keyPath: "id" });
      d.createObjectStore("meta");
    },
  });
  return dbp;
}

export async function getMeta<T>(key: string): Promise<T | undefined> {
  return (await db()).get("meta", key) as Promise<T | undefined>;
}

export async function setMeta(key: string, value: unknown) {
  await (await db()).put("meta", value, key);
}

export async function allLedger(): Promise<LedgerEntry[]> {
  const rows = await (await db()).getAllFromIndex("ledger", "byCreated");
  return rows.reverse();
}

export async function putLedger(entry: LedgerEntry) {
  await (await db()).put("ledger", entry);
  ledgerEvents.dispatchEvent(new Event("change"));
}

export async function getLedger(id: string) {
  return (await db()).get("ledger", id);
}

export const ledgerEvents = new EventTarget();

export async function knownMerchants(): Promise<KnownMerchant[]> {
  return (await db()).getAll("merchants");
}

export async function rememberMerchant(m: Omit<KnownMerchant, "lastSeen">) {
  await (await db()).put("merchants", { ...m, lastSeen: Date.now() });
}

export async function allSettlements(): Promise<Settlement[]> {
  return (await db()).getAll("settlements");
}

export async function putSettlement(s: Settlement) {
  await (await db()).put("settlements", s);
  ledgerEvents.dispatchEvent(new Event("change"));
}

/** Per-device monotonic counter, embedded in every voucher this device signs. */
export async function nextSeq(): Promise<number> {
  const n = ((await getMeta<number>("seq")) ?? 0) + 1;
  await setMeta("seq", n);
  return n;
}

export async function deviceId(): Promise<string> {
  let id = await getMeta<string>("deviceId");
  if (!id) {
    id = crypto.randomUUID().slice(0, 8);
    await setMeta("deviceId", id);
  }
  return id;
}

export type { RiskLevel };
