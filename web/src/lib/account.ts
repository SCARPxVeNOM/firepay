import { onAuthStateChanged, signInAnonymously, type User } from "firebase/auth";
import { doc, getDoc, serverTimestamp, setDoc } from "firebase/firestore";
import { auth, firestore } from "./firebase";
import { exportPublicKey, generateKeyPair } from "./crypto";
import { getMeta, setMeta } from "./db";

export interface Profile {
  uid: string;
  name: string;
  upi: string;
  publicKey: string;
}

/** Resolves once Firebase Auth has restored (or not) the persisted session. Works offline. */
export const authReady: Promise<User | null> = new Promise((resolve) => {
  const unsub = onAuthStateChanged(auth, (u) => {
    unsub();
    resolve(u);
  });
});

export async function loadProfile(): Promise<Profile | null> {
  const user = await authReady;
  const p = await getMeta<Profile>("profile");
  return user && p && p.uid === user.uid ? p : null;
}

/**
 * First-run setup (needs network once): anonymous Firebase account, a device signing key
 * that never leaves this browser, and the public half registered in Firestore so merchants
 * can confirm the voucher really came from this account.
 */
export async function createProfile(name: string, upi: string): Promise<Profile> {
  const cred = auth.currentUser ?? (await signInAnonymously(auth)).user;
  let keys = await getMeta<CryptoKeyPair>("keys");
  if (!keys) {
    keys = await generateKeyPair();
    await setMeta("keys", keys);
  }
  const profile: Profile = { uid: cred.uid, name: name.trim(), upi: upi.trim().toLowerCase(), publicKey: await exportPublicKey(keys.publicKey) };
  await setDoc(doc(firestore, "users", cred.uid), {
    name: profile.name,
    upi: profile.upi,
    key: profile.publicKey,
    updatedAt: serverTimestamp(),
  });
  await setMeta("profile", profile);
  return profile;
}

export async function signingKey(): Promise<CryptoKey> {
  const keys = await getMeta<CryptoKeyPair>("keys");
  if (!keys) throw new Error("No signing key on this device");
  return keys.privateKey;
}

export interface PublicProfile {
  name: string;
  upi: string;
  key: string;
}

const profileCache = new Map<string, PublicProfile | null>();

/** Another user's public profile (name, UPI ID, registered key). Cached per session. */
export async function publicProfile(uid: string): Promise<PublicProfile | null> {
  if (profileCache.has(uid)) return profileCache.get(uid)!;
  const snap = await getDoc(doc(firestore, "users", uid));
  const p = snap.exists() ? (snap.data() as PublicProfile) : null;
  profileCache.set(uid, p);
  return p;
}

/** Registered public key for a payer, or null if they have none. */
export async function registeredKey(uid: string): Promise<string | null> {
  return (await publicProfile(uid))?.key ?? null;
}
