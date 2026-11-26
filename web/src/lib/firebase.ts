import { initializeApp } from "firebase/app";
import { initializeAppCheck, ReCaptchaEnterpriseProvider } from "firebase/app-check";
import { getAuth } from "firebase/auth";
import { initializeFirestore, persistentLocalCache, persistentMultipleTabManager } from "firebase/firestore";
import { fetchAndActivate, getRemoteConfig, getValue } from "firebase/remote-config";
import { getAI, GoogleAIBackend } from "firebase/ai";

const env = import.meta.env;

export const firebaseApp = initializeApp({
  apiKey: env.VITE_FIREBASE_API_KEY,
  authDomain: env.VITE_FIREBASE_AUTH_DOMAIN,
  projectId: env.VITE_FIREBASE_PROJECT_ID,
  storageBucket: env.VITE_FIREBASE_STORAGE_BUCKET,
  messagingSenderId: env.VITE_FIREBASE_MESSAGING_SENDER_ID,
  appId: env.VITE_FIREBASE_APP_ID,
});

// App Check is enforced for Firebase AI Logic. Local dev uses the debug provider
// (token in .env.development.local, never bundled); deployed builds use reCAPTCHA Enterprise.
const debugToken = env.DEV ? env.VITE_APPCHECK_DEBUG_TOKEN : undefined;
if (debugToken || location.hostname === "localhost") {
  (self as unknown as { FIREBASE_APPCHECK_DEBUG_TOKEN: string | boolean }).FIREBASE_APPCHECK_DEBUG_TOKEN =
    debugToken || true;
}
export const appCheck = initializeAppCheck(firebaseApp, {
  provider: new ReCaptchaEnterpriseProvider(env.VITE_RECAPTCHA_ENTERPRISE_KEY || "debug-only"),
  isTokenAutoRefreshEnabled: true,
});

export const auth = getAuth(firebaseApp);

// Persistent cache: the merchant dashboard keeps working offline and writes queue until reconnect.
export const firestore = initializeFirestore(firebaseApp, {
  localCache: persistentLocalCache({ tabManager: persistentMultipleTabManager() }),
});

export const ai = getAI(firebaseApp, { backend: new GoogleAIBackend() });

// ---- Remote Config: payment limits and model routing, tunable without a release ----
const remoteConfig = getRemoteConfig(firebaseApp);
remoteConfig.settings.minimumFetchIntervalMillis = 60 * 60 * 1000;
remoteConfig.defaultConfig = {
  offline_voucher_max_inr: 2000,
  offline_daily_cap_inr: 5000,
  risk_amount_multiplier: 3,
  cloud_parse_model: "gemini-3.5-flash-lite",
  cloud_vision_model: "gemini-3.8-flash",
  cloud_reconcile_model: "gemini-3.8-flash",
  cloud_fallback_model: "gemini-3.5-flash-lite",
};

export const configReady = navigator.onLine
  ? fetchAndActivate(remoteConfig).catch(() => false)
  : Promise.resolve(false);

export const rc = {
  num: (k: string) => getValue(remoteConfig, k).asNumber(),
  str: (k: string) => getValue(remoteConfig, k).asString(),
};
