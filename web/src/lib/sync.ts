import {
  collection,
  doc,
  getDocs,
  onSnapshot,
  query,
  serverTimestamp,
  setDoc,
  updateDoc,
  where,
} from "firebase/firestore";
import { firestore } from "./firebase";
import { allLedger, deviceId, putLedger, type LedgerEntry } from "./db";
import type { Profile } from "./account";
import type { ClaimDoc, SettlementDoc } from "./reconcile";

const claimId = (voucherId: string, uid: string, dev: string) => `${voucherId}_${uid}_${dev}`;

function claimFor(e: LedgerEntry, me: Profile, dev: string): ClaimDoc {
  const p = e.payload;
  return {
    voucherId: p.id,
    role: e.direction === "sent" ? "payer" : "payee",
    uploaderUid: me.uid,
    deviceId: dev,
    payerUid: p.payer.uid,
    merchantUid: e.direction === "received" ? me.uid : (p.payee.uid ?? null),
    payeeUpi: (e.direction === "received" ? me.upi : (p.payee.upi ?? "")).toLowerCase(),
    code: e.code,
    hash: e.hash,
    amt: p.amt,
    ts: p.ts,
  };
}

let syncing = false;

/**
 * Push every pending voucher on this device to Firestore. Doc ids are deterministic,
 * so retries are idempotent. Returns the number synced.
 */
export async function syncLedger(me: Profile): Promise<number> {
  if (syncing || !navigator.onLine) return 0;
  syncing = true;
  try {
    const dev = await deviceId();
    const ledger = await allLedger();
    const pending = ledger.filter((e) => e.status === "pending");
    for (const e of pending) {
      const c = claimFor(e, me, dev);
      await setDoc(doc(firestore, "claims", claimId(c.voucherId, me.uid, dev)), { ...c, syncedAt: serverTimestamp() });
      await putLedger({ ...e, status: "synced", syncedAt: Date.now() });
    }
    // The shop may claim a voucher after the buyer synced it, so keep linking until every sent voucher has its merchant.
    if (ledger.some((e) => e.direction === "sent" && !e.merchantUid)) await linkBuyerCopies(me, dev);
    return pending.length;
  } finally {
    syncing = false;
  }
}

/**
 * When a buyer comes online they learn which merchant account claimed each voucher and
 * tag their own copy with it, so the merchant's audit can cross-check both copies.
 */
async function linkBuyerCopies(me: Profile, dev: string) {
  const snap = await getDocs(query(collection(firestore, "claims"), where("payerUid", "==", me.uid)));
  const merchantOf = new Map<string, string>();
  for (const d of snap.docs) {
    const c = d.data() as ClaimDoc;
    if (c.role === "payee" && c.merchantUid) merchantOf.set(c.voucherId, c.merchantUid);
  }
  for (const d of snap.docs) {
    const c = d.data() as ClaimDoc;
    if (c.role === "payer" && c.uploaderUid === me.uid && !c.merchantUid && merchantOf.has(c.voucherId)) {
      await updateDoc(doc(firestore, "claims", claimId(c.voucherId, me.uid, c.deviceId ?? dev)), {
        merchantUid: merchantOf.get(c.voucherId),
      });
    }
  }
  for (const e of await allLedger()) {
    const m = merchantOf.get(e.id);
    if (e.direction === "sent" && !e.merchantUid && m) await putLedger({ ...e, merchantUid: m });
  }
}

export function watchMerchantClaims(merchantUid: string, cb: (claims: ClaimDoc[]) => void) {
  return onSnapshot(query(collection(firestore, "claims"), where("merchantUid", "==", merchantUid)), (s) =>
    cb(s.docs.map((d) => d.data() as ClaimDoc)),
  );
}

export function watchSettlements(field: "merchantUid" | "payerUid", uid: string, cb: (s: SettlementDoc[]) => void) {
  return onSnapshot(query(collection(firestore, "settlements"), where(field, "==", uid)), (s) =>
    cb(s.docs.map((d) => ({ ...(d.data() as Omit<SettlementDoc, "id">), id: d.id }))),
  );
}

export async function recordSettlement(s: SettlementDoc) {
  await setDoc(doc(firestore, "settlements", s.id), { ...s, updatedAt: serverTimestamp() }, { merge: true });
}

export function watchMyClaims(payerUid: string, cb: (claims: ClaimDoc[]) => void) {
  return onSnapshot(query(collection(firestore, "claims"), where("payerUid", "==", payerUid)), (s) =>
    cb(s.docs.map((d) => d.data() as ClaimDoc)),
  );
}
