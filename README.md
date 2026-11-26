# FirePay

Pay at the kirana when there's no signal.

FirePay lets a buyer hand a shopkeeper a **signed payment voucher** as a QR code, with no network on either side. The shop checks the voucher offline in milliseconds. When either phone is back online, the vouchers sync, and the buyer settles everything owed to that shop in **one UPI payment** from their own UPI app. FirePay never holds or moves money.

The AI helps at each step and always says where it ran. **Hybrid inference with Firebase AI Logic** runs each task on the phone or in the cloud, depending on privacy, connectivity and how hard the task is.

- **Web app (installable PWA):** https://firepay-hybrid-2026.web.app
- **Android app:** Kotlin and Jetpack Compose, in [`android/`](android)
- Both apps use the same voucher format and Firebase backend. A voucher signed on Android verifies on the web, and the reverse.

## Where the AI runs

Every AI step shows a chip with the engine it ran on (**On this phone**, **In the cloud** or **Local rules**) and its latency. The Khata tab keeps a log of every step.

| Step | Mode | Why |
|---|---|---|
| **Read the bill.** Hinglish text or speech ("dedh sau Ramesh Kirana ko, 2 doodh") becomes amount, payee and items. | `PREFER_ON_DEVICE` | Runs free, private and offline on Gemini Nano. Falls back to the cloud, then to a deterministic Hinglish parser so it still works with no model and no signal. |
| **Safety check before approving.** Lookalike payee names, amounts unusual for this buyer, payment velocity, offline caps, and scam-pressure language ("KYC", "jaldi warna block"). | `ONLY_ON_DEVICE` | The buyer's spending history must never leave the phone. With no local model it falls back to keyword rules, never to the cloud. |
| **Match the bill photo.** Reads a handwritten kirana slip and checks its total against the voucher. | `PREFER_IN_CLOUD` | Handwriting needs the bigger model. A lighter cloud model takes over if the primary is overloaded, and Nano covers it when signal drops. |
| **Reconcile the shop's khata** (web shop dashboard). Cross-checks the buyer's and shop's copies of every voucher and explains mismatches in English or Hinglish. | `ONLY_IN_CLOUD` | Needs vouchers from many devices, so it only makes sense once synced. |

Model names and payment limits come from **Remote Config**, so they can be changed without a release.

## How a payment works

1. **Buyer** types or says the bill. AI drafts the voucher. The on-device safety gate runs, and the buyer approves.
2. The phone signs the voucher with an **ECDSA P-256 key that never leaves the device**: a non-extractable WebCrypto key on the web, an Android Keystore key (StrongBox where available) on Android. The voucher becomes a QR code: `FPV1.<base64url(json)>.<signature>`.
3. **Shop** scans it. The signature, payee, offline limit, replay and age checks all run locally, with no network.
4. When online, each phone uploads its copy as a Firestore claim. Firestore rules validate both apps' writes.
5. **Settle**: vouchers owed to each shop are combined into one `upi://pay` link and opened in the buyer's UPI app. The shop confirms, and both ledgers mark the vouchers settled.

## Security

- **App Check** protects every AI Logic and Firestore call:
  - Web: reCAPTCHA Enterprise in production, a debug token in local dev only.
  - Android: Play Integrity in release builds, the debug provider in debug builds.
- Android AI requests use **limited-use App Check tokens**, so a captured token can't be replayed.
- Private signing keys can't be exported on either platform. Only the public key is published, at `users/{uid}`.
- **Offline caps** (per voucher and per day) are hard stops that can't be overridden. A high-risk voucher needs an explicit "nobody is pressuring me" confirmation.

## Repository layout

```
web/        React + Vite PWA (buyer, shop collect, khata, settle, shop dashboard)
android/    Kotlin + Jetpack Compose app (buyer, shop collect, khata, settle)
firestore.rules, firestore.indexes.json, remoteconfig.template.json, firebase.json
```

## Running it yourself

You need a Firebase project on the Blaze plan with **Firebase AI Logic** (Gemini Developer API), **Anonymous auth**, **Firestore**, **Remote Config** and **App Check** enabled.

```bash
firebase use <your-project>
firebase deploy --only firestore,remoteconfig,auth
```

### Web

```bash
cd web
npm install
firebase apps:sdkconfig web    # copy the values into web/.env.local (see web/.env.example)
npm run dev                    # http://localhost:5173
npm test                       # voucher, crypto, parser and risk tests
```

- **App Check:**
  - Register the web app with a reCAPTCHA Enterprise key, and put the key in `VITE_RECAPTCHA_ENTERPRISE_KEY`.
  - For local dev, register a debug token in **Console → App Check → Manage debug tokens**. Put it in `web/.env.development.local` as `VITE_APPCHECK_DEBUG_TOKEN`. That file is gitignored and only read by `vite dev`, so the token never reaches a production build.
- **On-device AI:** use desktop Chrome with Gemini Nano available (the Prompt API). Tap **Enable on-device AI** in the status bar to start the model download. Other browsers fall back to the cloud automatically.

### Android

Requires Android Studio (JDK 17+) and Android 8.0+ (API 26).

```bash
cd android
firebase apps:sdkconfig android > app/google-services.json
echo "APP_CHECK_DEBUG_TOKEN=$(uuidgen)" >> local.properties
firebase appcheck:debugtokens:create "$(grep APP_CHECK_DEBUG_TOKEN local.properties | cut -d= -f2)" \
  --app <your Android app id> --display-name "Android dev"   # or Console → App Check → Manage debug tokens
./gradlew :app:installDebug
./gradlew :app:testDebugUnitTest
```

- **On-device AI** uses Gemini Nano through AICore (`firebase-ai-ondevice`). It needs a supported phone, such as a recent Pixel or Galaxy S, and doesn't run on emulators. Tap **Enable on-device AI** in the status strip to download the model. Without it, every step still works through the cloud or the rule fallbacks.
- **Cross-platform voucher tests:**
  - `CoreTest` verifies a voucher signed by the web app's WebCrypto code (`app/src/test/resources/web-voucher.txt`).
  - It also writes an Android-signed voucher, which `node app/src/test/resources/web-vector.mjs --verify app/build/interop/android-voucher.txt` checks the way the web app does.
- **Deep link:** `firepay://voucher?c=FPV1...` opens Collect with the code filled in.

## Licence

Apache-2.0. See [LICENSE](LICENSE). Fonts: Anek Latin and Mukta, SIL Open Font License (`android/third_party/fonts`).
