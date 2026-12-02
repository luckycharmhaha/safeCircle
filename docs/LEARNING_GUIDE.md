# SafeCircle: learning guide, roadmap and interview prep

You don't need to know Kotlin or Compose yet. Learn them **through this codebase**: each week
below pairs a concept with the exact file where it's used.

---

## Part 1: 4-week learning path

### Week 1: Kotlin basics (you know Java, so this goes fast)
Do the free **Kotlin Koans** (play.kotlinlang.org/koans) or the "Kotlin for Java developers" course.
Focus on the parts this app uses:

| Concept | Java equivalent | See it in |
|---|---|---|
| `val` / `var`, type inference | `final` / normal variable | everywhere |
| Null safety: `?`, `?.`, `?:` | manual null checks | `SosManager.kt`, `trigger()` |
| `data class` | POJO + equals/hashCode/toString | `data/model/Models.kt` |
| `enum class` with properties | enum | `AlertType` in `Models.kt` |
| Lambdas, `map`, `filter`, `count` | Streams | `ScreamDetector.kt` |
| `object` (singleton) | static class | `service/Notifications.kt` |
| Extension/scope functions `let`, `also`, `apply` | (none) | `LocationRepository.kt` |

### Week 2: Coroutines and Flow (async code)
- `suspend fun` is a function that can pause without blocking a thread. It replaces callbacks.
  Compare `AuthRepository.signIn()` with the Java `addOnCompleteListener` callbacks you used before.
- `Flow` is a stream of values over time. `callbackFlow` turns a Firebase listener into a Flow:
  see `GroupRepository.myGroups()`.
- `StateFlow` + `stateIn` is how a ViewModel exposes state to the UI: see `GroupsViewModel`.
- Watch the official Android "Kotlin coroutines" codelab.

### Week 3: Jetpack Compose (UI without XML)
- The UI is a **function of state**. When state changes, Compose redraws only what changed.
- Start with `ui/contacts/ContactsScreen.kt`, the simplest screen: a form plus a list.
- Then read `ui/home/HomeScreen.kt` (permissions, state, cards) and `ui/AppRoot.kt` (navigation).
- Do the official "Jetpack Compose basics" codelab first.

### Week 4: Android system pieces and the AI parts
- **Foreground service** (`service/GuardianService.kt`): why it's needed (Android kills background work) and why it shows a notification.
- **Runtime permissions** (`HomeScreen.kt`, `requiredPermissions`).
- **ML**: read `ml/MotionAnalyzer.kt` alongside its test `MotionAnalyzerTest.kt`, then `ml/ScreamDetector.kt`.

**Rule for yourself:** before an interview, you should be able to explain every file without looking.
Change things (thresholds, UI text, the countdown) and watch what happens. That's how it sticks.

---

## Part 2: How the AI/ML works (explain this in interviews)

### Scream / distress detection (`ScreamDetector.kt`)
- **Model:** YAMNet, a MobileNet-v1 CNN from Google trained on **AudioSet** (2M+ YouTube clips, 521 sound classes).
- **Pipeline:** microphone, then 16 kHz mono audio, then ~0.975 s frame, then log-mel spectrogram (inside the model), then CNN, then 521 class scores.
- **Our decision logic:** keep only distress classes (Screaming, Shout, Yell, Crying, Glass, Shatter…);
  score ≥ 0.35; must appear in **2 of the last 4 frames** (temporal smoothing to reduce false positives).
- **Why on-device (TFLite):** privacy (audio never uploaded), works offline, low latency, no server cost.
- **Known limits:** TV/movie screams; noisy environments. Mitigated by smoothing, the 10 s cancel window, and a cooldown.

### Fall and struggle detection (`MotionAnalyzer.kt`)
- Accelerometer at ~50 Hz. Signal magnitude in g: `sqrt(x²+y²+z²)/9.81`, which makes it independent of phone orientation.
- **Fall = 3-stage state machine:** free-fall (< 0.4g), then impact (> 2.5g within 1 s), then stillness (std-dev < 0.1g, 2 s later).
- **Struggle:** ≥ 8 peaks above 2.7g in a 3 s sliding window.
- It's **rule-based** right now, which is honest to say. Phase 2 turns it into a **trained classifier** (below).
- It's pure Kotlin with no Android code, so it's **unit-tested on the JVM** with synthetic signals.

### Why the 10-second countdown matters
Any ML detector has false positives. A good product design question to raise in an interview:
*"What's worse, a missed emergency or a false alarm that makes your family ignore future alerts?"*
The cancel window plus cooldown is the precision/recall trade-off, made in the product instead of only in the model.

---

## Part 3: Roadmap (build these next, in order)

### Phase 1 (done): core app + 2 on-device AI detectors
Auth, circles with join codes, live map, SOS (SMS + circle alert), guardian service, scream detection, fall/struggle detection, security rules, unit tests.

### Phase 2: real ML training (the biggest placement boost)
1. **Train your own fall/activity classifier** in Python (Google Colab, free):
   - Dataset: **SisFall** or **MobiFall** (public fall-detection datasets).
   - Features: windowed mean, std, min, max, signal magnitude area, peak count (same idea as `MotionAnalyzer`).
   - Models: compare Random Forest vs. a small 1D-CNN. Report **precision, recall, F1, confusion matrix**.
   - Export the CNN to `.tflite` and replace the thresholds in `MotionAnalyzer`. Keep the unit tests.
2. **Trip anomaly detection** ("Track my trip"): user enters a destination and expected route; the app
   flags **route deviation** (distance from route polyline > X m), **unexpected long stops**, or **no arrival by ETA**,
   then asks "Are you OK?" and auto-alerts if there's no answer.
3. **Push notifications with FCM + Cloud Functions**, so guardians get alerts even when their app is closed
   (right now they need guardian mode on).

### Phase 3: data and backend
4. **Unsafe-zone heatmap:** users report incidents (type, time, location). A small **Python FastAPI** backend
   clusters them with **DBSCAN** (density-based, so it finds hotspots without choosing K) and weights them by recency and time of day.
5. **Safe route suggestion:** score candidate routes (Google Directions alternatives) by how much they pass through risk clusters.
6. **Evidence capture:** on SOS, record 30 s of audio/video and upload it to Firebase Storage.

Stop after Phase 2 if time is short. A trained model with real metrics is worth more than many half-done features.

---

## Part 4: Placements

### Will it stand out?
- A **basic** women-safety app (location + SOS + Firebase) is one of the most common student projects in India.
  Interviewers have seen it hundreds of times. On its own it does **not** stand out.
- **This version can stand out** because of things most of those projects don't have:
  on-device ML inference, a background service architecture, an offline-first SOS design, security rules,
  unit tests, and (after Phase 2) **a model you trained yourself with measured precision and recall**.
- What really decides it: **can you explain the trade-offs?** Why on-device? Why smoothing? Why SMS first?
  How do you handle false positives? How does it scale? If you can answer those, it's a strong project.
- Add a 60-second **demo video** (screen-record + a second phone receiving the alert) and a clean GitHub README.

### Resume bullets (update numbers once you have real ones)
- Built **SafeCircle**, an Android safety app (Kotlin, Jetpack Compose, MVVM, Firebase) with real-time location sharing across private circles and one-tap SOS via SMS and in-app alerts.
- Integrated **on-device AI distress detection** using TensorFlow Lite (YAMNet audio CNN) with temporal smoothing to auto-trigger SOS on screams or breaking glass; all audio processed locally for privacy.
- Implemented **fall and struggle detection** from accelerometer signals with a cancellable 10-second countdown to control false alarms; *(Phase 2: trained a 1D-CNN on SisFall reaching X% F1)*.
- Designed an **offline-first SOS pipeline** (SMS before network, queued Firestore writes, timeouts) and Firestore security rules enforcing per-circle access.

### Likely interview questions (prepare answers)
1. Walk me through what happens, step by step, from the moment someone screams to the guardian's phone buzzing.
2. Why a foreground service? What happens to it on Android 12+ / when the phone is in Doze mode?
3. How does `callbackFlow` work? What does `awaitClose` do and what leaks if you forget it?
4. How did you reduce false positives? What's the precision/recall trade-off here?
5. Why TFLite on-device instead of sending audio to a server?
6. How are Firestore security rules protecting a circle's location data? What's still weak? (Answer: anyone signed in can read circle docs to look up join codes. The fix is a Cloud Function for joining.)
7. How would this scale to 1M users? (Location write frequency, Firestore costs, batching, FCM fan-out.)
8. What does `StateFlow` give you over `LiveData`? Why MVVM?
9. Battery impact: how often do you sample location and audio, and how would you reduce it?
