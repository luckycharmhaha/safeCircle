# SafeCircle: AI-powered women's safety app (Android)

Real-time location sharing in private circles, one-tap SOS, and **on-device AI that raises an
alert automatically** when it hears a scream or detects a fall or struggle.

**Stack:** Kotlin · Jetpack Compose · MVVM · Coroutines/Flow · Firebase Auth + Firestore ·
Fused Location Provider · Google Maps Compose · TensorFlow Lite (YAMNet) · Foreground Services

## Features

| Feature | How it works |
|---|---|
| Private circles | Create a circle, share a 6-character join code; members see each other live on a map |
| Live location | Foreground service + Fused Location Provider → Firestore, every ~10 s / 5 m |
| SOS button | 3 s cancellable countdown → SMS with Google Maps link to emergency contacts, plus alert to all circles, plus red pin on the map |
| **AI scream detection** | YAMNet (TFLite, 521 sound classes) classifies 1 s audio frames on-device; screams/crying/glass-breaking must appear in 2 of the last 4 frames |
| **Fall & struggle detection** | Accelerometer signal analysis: free-fall → impact → stillness state machine; peak counting for violent shaking (unit-tested) |
| False-alarm control | Automatic alerts show a 10 s "I'm safe, cancel" notification before sending; 2-minute cooldown |
| Works offline | SMS goes first and needs no data; Firestore writes are queued offline and sync later |
| Guardian notifications | Circle members get a high-priority notification that opens the location in Maps |
| Security rules | Firestore rules: only members read a circle's data; users can only write their own location and alerts |

## Project layout

```
app/src/main/java/com/safecircle/app/
├── SafeCircleApp.kt         Application + AppContainer (manual dependency injection)
├── MainActivity.kt
├── data/
│   ├── model/Models.kt      Firestore data classes + schema notes
│   ├── repo/                Auth, Group, Location, Contact, Alert repositories
│   └── Settings.kt          detector on/off switches
├── ml/
│   ├── ScreamDetector.kt    TFLite YAMNet audio classification
│   ├── MotionAnalyzer.kt    pure-Kotlin fall/struggle detection (unit-tested)
│   └── MotionDetector.kt    accelerometer → analyzer
├── service/
│   ├── GuardianService.kt   foreground service: location + detectors + alert listener
│   └── Notifications.kt
├── sos/SosManager.kt        the one place an SOS is raised
└── ui/                      Compose screens + ViewModels (auth, home, groups, map, contacts)
app/src/main/assets/yamnet.tflite   on-device audio model (4 MB)
firestore.rules                     paste into Firebase console
```

## Setup (about 20 minutes)

1. **Install Android Studio** (latest stable). Open this folder with *File → Open*.
   Let it finish the Gradle sync. If it asks to create the Gradle wrapper, accept.
2. **Create a Firebase project** at https://console.firebase.google.com
   - Add an Android app with package name `com.safecircle.app`.
   - Download `google-services.json` and put it in the `app/` folder.
   - *Build → Authentication → Sign-in method*: enable **Email/Password**.
   - *Build → Firestore Database*: create the database, then paste `firestore.rules` into the **Rules** tab and click Publish.
3. **Google Maps key** (for the Map tab):
   - In Google Cloud Console (same project as Firebase), enable **Maps SDK for Android** and create an API key.
   - Add this line to `local.properties` in the project root: `MAPS_API_KEY=your_key_here`
4. Run on a **real phone** (emulators have no real microphone or motion sensors, and can't send SMS).
   Use a second phone or the emulator as the "guardian" in the same circle to see alerts arrive.

## Run the tests

In Android Studio, open `app/src/test/.../MotionAnalyzerTest.kt` and click the green arrow, or run `./gradlew test`.

See **[docs/LEARNING_GUIDE.md](docs/LEARNING_GUIDE.md)** for the learning path, roadmap, and interview prep.
