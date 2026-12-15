# SafeCircle: a women's safety app with on-device AI (Android)

SafeCircle lets a group of trusted people (a "circle") see each other's live location and get an alert
the moment one of them is in danger. The alert can be sent with one tap on the **SOS** button, or
**automatically**: the phone listens for a **scream** with a model I trained, and watches the motion
sensors for a **fall** or a **struggle**. All AI runs **on the phone**: audio never leaves the device.

**[⬇ Download the APK](https://github.com/luckycharmhaha/safeCircle/releases/latest)** (Android, not on the Play Store yet, so Android will ask you to allow "unknown apps")

<!-- SCREENSHOTS -->

**Built with:** Kotlin · Jetpack Compose · MVVM · Coroutines / Flow · Firebase Auth + Firestore + Hosting ·
Fused Location Provider · MapLibre + OpenStreetMap · TensorFlow Lite (LiteRT) · Foreground Services ·
Python / TensorFlow / Google Colab for model training

## What it does

| Feature | How it works |
|---|---|
| **Private circles** | Create a circle and share an invite link. With the app installed, the link opens it directly (Android App Links) and joins in one tap; without it, a web page explains the app and offers the download |
| **Live location** | A foreground service sends the location to Firestore every ~10 s / 5 m; members see each other on an OpenStreetMap map (MapLibre, no API key or billing needed), SOS members in red |
| **SOS button** | 3 s cancellable countdown, then an SMS with a Google Maps link to emergency contacts, an alert to every circle, and a red pin on the map |
| **AI scream detection** | My own classifier on top of Google's YAMNet audio embeddings, running on the phone every 0.48 s. Glass breaking and gunshots are also caught |
| **Fall & struggle detection** | Accelerometer state machine: free fall (≥ 100 ms) → hard impact → stillness = fall; repeated violent peaks = struggle or snatch |
| **False-alarm control** | Automatic alerts show a 10 s "I'm safe, cancel" notification first, then a 2-minute cooldown. A **test mode** runs everything but sends nothing |
| **Works without internet** | The SMS goes first and needs no data; Firestore queues writes offline and syncs later |
| **Security** | Firestore rules: only members can read a circle; users can only write their own location and alerts |

## The scream model

Google's YAMNet recognises 521 kinds of sound, but used on its own ("is *Screaming* among the top classes?")
it **missed 69% of screams** in my test set. So I trained a small classifier on top of it.

- **Data:** 862 screams and ~6,600 other sounds from three public datasets (Kaggle Human Screaming Detection,
  ESC-50, UrbanSound8K). Split 70 / 15 / 15 **by recording**, so clips from one recording never appear in both training and test.
- **Model:** YAMNet embeddings (frozen, 1024 numbers per 0.96 s frame) → Dense(256) → sigmoid. Exported as one
  17 MB TFLite file that gives both YAMNet's 521 scores and the scream probability.
- **Hard negatives:** my first version raised false alarms on crowds, children and laughter. I listened to those errors, added
  UrbanSound's *children playing* and *street music* as negatives, and recall rose from 0.81 to 0.90 on the same test set.
- **Threshold 0.93**, chosen on the validation set. I favoured recall: a missed scream costs far more than a false alarm, and the 10 s cancel window makes false alarms cheap.
- **Temporal smoothing:** an alert needs 2 positive frames out of the last 4 (about 2 seconds), not one loud moment.

**Test set results** (129 screams, 1,033 other sounds, evaluated once):

| Model | Precision | Recall | F1 | False alarms | Missed screams |
|---|---|---|---|---|---|
| YAMNet on its own | 0.784 | 0.310 | 0.444 | 11 | 89 |
| **My model** (threshold 0.93) | **0.812** | **0.837** | **0.824** | 25 | **21** |

<img src="ml/results/pr_curve.png" alt="Precision-recall curve: my model (AP 0.689) is above YAMNet on its own (AP 0.539) at every recall" width="480">

Training notebook: [`ml/scream_detector.ipynb`](ml/scream_detector.ipynb) · metrics: [`ml/results/`](ml/results/)

**Known limitation (found on a real phone):** normal speech, laughter and crying sometimes score above the threshold.
The training clips are clean recordings, while a phone microphone in a real room sounds different. Next step: record these
sounds on the phone itself, add them as training data, and retrain.

## How it fits together

```
Phone                                                     Firebase
┌─────────────────────────────────────────────┐          ┌──────────────────────────┐
│ GuardianService (foreground service)        │          │ Auth (email / password)  │
│  ├─ location ───────────────────────────────┼────────▶ │ Firestore                │
│  ├─ ScreamDetector: mic → TFLite model      │          │  users, circles,         │
│  │     → DistressDecider (2 of 4 frames)    │          │  locations, alerts       │
│  ├─ MotionDetector: accelerometer           │          │  (security rules)        │
│  │     → MotionAnalyzer (fall / struggle)   │          │ Hosting: invite page +   │
│  └─ circle alert listener → notification    │ ◀─────── │  assetlinks.json         │
│                                             │          └──────────────────────────┘
│ SosManager: the one place an alert is sent  │
│  10 s cancel → SMS + circle alert + map pin │
│ UI: Jetpack Compose screens + ViewModels,   │
│     map: MapLibre + OpenStreetMap tiles     │
└─────────────────────────────────────────────┘
```

```
app/src/main/java/com/safecircle/app/
├── data/          Firestore models and repositories (auth, circles, location, contacts, alerts)
├── ml/            ScreamDetector, DistressDecider, MotionDetector, MotionAnalyzer
├── service/       GuardianService + notifications
├── sos/           SosManager
└── ui/            Compose screens: auth, home, circles (+ invite links), map, contacts
ml/                training notebook and results
public/            invite web page + Android App Links file (Firebase Hosting)
```

**Tests:** 17 unit tests for the decision logic: fall/struggle detection (including "putting the phone down
is not a fall", a false alarm found on the phone), the scream "2 of 4 frames" rule, and invite link parsing.
Run them with `./gradlew test`.

## What I'd do next

- Retrain the scream model with recordings made on the phone, to cut false alarms on speech and laughter.
- Replace the hand-tuned fall rules with a classifier trained on the SisFall dataset.
- Send alerts from a server (Cloud Functions + push notifications) instead of from the phone.

## Run it yourself

1. Open this folder in **Android Studio** and let Gradle sync.
2. Create a **Firebase** project, add an Android app with package `com.safecircle.app`, and put its
   `google-services.json` in `app/`. Enable **Email/Password** sign-in, create **Firestore**, and publish `firestore.rules`.
3. Run on a **real phone** (emulators have no real microphone or motion sensors and can't send SMS).
   Keep **Test mode** on while trying the automatic alerts.

See [docs/LEARNING_GUIDE.md](docs/LEARNING_GUIDE.md) for how the code works, step by step.

## Credits

- Fake-call voices: [ElevenLabs](https://elevenlabs.io) (free plan, non-commercial use with attribution).
