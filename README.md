# Turnix

Turnix is a Kotlin and Jetpack Compose Android Tic Tac Toe app targeting Firebase Spark. It uses Google Authentication, Cloud Firestore and App Check. Computer practice runs locally, and only a valid online line win earns 10 virtual coins.

## Build

Open the existing project in Android Studio and sync with JDK 21 and Android SDK Platform 37. Keep the existing `app/google-services.json`. The application ID is `com.shashidharak.turnix`.

```sh
./gradlew :app:assembleDebug :app:compileReleaseKotlin :app:lintDebug :app:testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. See [local verification](test/README.md) for Firestore emulator tests and [Android acceptance](test/ACCEPTANCE.md) for the two-device checklist.

## Firebase Console

Use the existing project `turnix-battle`. These are Console steps for the project owner.

1. Under **Authentication → Sign-in method**, verify Google is enabled. Under **Project settings → Your apps**, check debug and release signing fingerprints. Use `./gradlew :app:signingReport` to get the debug certificate fingerprints. If OAuth configuration changes, download the updated Android configuration from the same Firebase project. [Google sign-in setup](https://firebase.google.com/docs/auth/android/google-signin)
2. Under **Firestore Database → Rules**, review and publish [firestore.rules](firebase/firestore.rules) to the default database. Under **Realtime Database → Rules**, publish [database.rules.json](firebase/database.rules.json) to the existing RTDB instance to keep it locked. Review any existing rules for unrelated apps sharing the project before publishing.
3. Under **App Check**, register the Android app for Play Integrity using the release or Play app-signing SHA-256. In **Manage debug tokens**, register the development token privately. Verify valid debug and Play Integrity requests before turning on Firestore enforcement. [Play Integrity setup](https://firebase.google.com/docs/app-check/android/play-integrity-provider/) · [Debug provider setup](https://firebase.google.com/docs/app-check/android/debug-provider)

## Data and limits

The search queue uses one 90-second slot. Private sessions enforce one active match per player. Firestore listeners deliver participant-only match updates, and rules enforce ten-second turns using server timestamps. A winning move, profile increment and match-ID ledger entry must commit in one transaction. The wallet reads up to 50 wins. Profiles and ledgers are private, and registered players can read only the matchmaking slot's public name and UID. RTDB is locked and unused.

Mark assignment is randomized by the joining Android client. Firestore rules enforce one X, one O and X first, but cannot prove the randomness of a modified client. The rules prove legal play and a line win. They cannot prove that two legitimate Google accounts played competitively or prevent deliberate losses. Coins have no cash or redemption value. An expired battle is closed by a participant when they return. Expired queue slots are reclaimed on demand, and completed match documents remain in Firestore. There is no automatic deletion service. The on-screen countdown is approximate; only Firestore's clock determines move validity.
