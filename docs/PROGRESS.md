# SafeCircle: progress log

## Session 1 (2–3 Dec 2026)

### Decisions
- **Language:** Kotlin + Jetpack Compose (user knows Java, learning Kotlin through this project).
- **Goal:** strong placement project; AI/ML is what makes it stand out.
- **Honesty rule for interviews:** YAMNet is Google's pre-trained model, used as-is. Don't claim it was trained by us.

### Built (Phase 1): all working on a real phone
- Auth (email/password), circles with 6-char join codes, emergency contacts
- SOS button (3 s countdown) → SMS + circle alert + red map pin; "I'm safe"; call contact
- Guardian mode foreground service (location + microphone)
- AI scream detection (YAMNet TFLite, temporal smoothing)
- Fall/struggle detection (rule-based, 5/5 unit tests pass)
- 10 s cancel countdown + 2 min cooldown for automatic alerts
- Firestore security rules (published in the Firebase console)

### Environment set up
- Android SDK at `C:\Users\mitru\AppData\Local\Android\Sdk` (platform 35, build-tools 35/34, platform-tools; licenses accepted)
- Gradle 8.11.1 at `C:\Users\mitru\AppData\Local\gradle-dl\gradle-8.11.1` (wrapper also in repo)
- `local.properties` has `sdk.dir` (no Maps key yet)
- Firebase project: `safecircle-fb7b7`; real `google-services.json` is in `app/` (git-ignored)
- Test phone: Samsung Galaxy A26 (Android 16), USB debugging authorised
- Build: `gradle assembleDebug` takes ~1 min; install with `adb install -r app/build/outputs/apk/debug/app-debug.apk`

### Verified on the phone
- Sign-up ✅ · permissions ✅ · guardian mode (location + mic) ✅
- Manual SOS alert ✅ · "I'm safe" ✅ · **shake → automatic STRUGGLE alert** ✅
- Offline behaviour: no crash when Wi-Fi had no internet ✅

### Not yet checked
- Did the SOS **SMS** arrive at the contact?
- **Scream test** (play a scream video near the phone with guardian mode on)

### To-do / next session
1. **Quick fix:** motion alerts show a fake "AI confidence 80%" (hard-coded). Show confidence only for scream alerts; for motion, show what was detected instead.
2. **Android Studio:** the winget install failed (network timeout). Download it in the browser from developer.android.com/studio.
3. Pick the next step:
   - A: Google Maps API key (needs Cloud billing) → add `MAPS_API_KEY=` to `local.properties`
   - B: second phone to test circle alerts between two people
   - **C: Phase 2, train our own models (recommended):**
     - scream detector: transfer learning on YAMNet embeddings (Colab), measure precision/recall vs. plain YAMNet
     - fall/struggle classifier trained on SisFall, replacing the rule-based thresholds
4. Later: Google Sign-In, FCM push via Cloud Functions, trip anomaly detection, unsafe-zone heatmap (DBSCAN).
