# Turnix

## Release build and signing

Release builds enable R8 full-mode optimization and resource shrinking. Play App Bundles split ABI, language and density resources for each device. The Firebase App Check debug provider and Compose tooling are debug-only.

The release signing key is kept outside this repository. To sign release APKs and AABs, configure these properties in the local Gradle user properties file or CI secret properties (never commit the values):

```properties
turnixReleaseStoreFile=/absolute/path/to/turnix-release.jks
turnixReleaseStorePassword=...
turnixReleaseKeyAlias=...
turnixReleaseKeyPassword=...
```

The equivalent environment variables are `TURNIX_RELEASE_STORE_FILE`, `TURNIX_RELEASE_STORE_PASSWORD`, `TURNIX_RELEASE_KEY_ALIAS` and `TURNIX_RELEASE_KEY_PASSWORD`. With all four configured, `assembleRelease` and `bundleRelease` use the existing key; with none configured, local release artifacts are unsigned. A partial configuration fails the build.

Turnix is a Kotlin and Jetpack Compose Android game for Firebase Spark. Google Authentication, Cloud Firestore and App Check support six games in online and local computer modes. Realtime Database is locked. The application ID is `com.shashidharak.turnix`.

## Build and verify

Use the existing Android Studio project, JDK 21 and Android SDK Platform 37. Keep the existing `app/google-services.json`.

```sh
./gradlew :app:assembleDebug :app:compileReleaseKotlin :app:lintDebug :app:testDebugUnitTest
npm --prefix test ci
cd firebase
firebase emulators:exec --only firestore,database --project demo-turnix 'npm --prefix ../test test'
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The emulator tests exercise a local demo project. See [device verification](test/ACCEPTANCE.md) for Google OAuth, App Check and Android UI checks.

## Firebase Console

Use the existing project `turnix-battle`.

1. Review and publish [firestore.rules](firebase/firestore.rules) under **Firestore Database → Rules** for the default database. Publish [database.rules.json](firebase/database.rules.json) under **Realtime Database → Rules**. Review existing rules first if the project hosts other apps. Both files can be published while remaining on Spark.
2. Under **Authentication → Sign-in method**, verify that Google is enabled. Check the debug and release signing fingerprints under **Project settings → Your apps**. Use `./gradlew :app:signingReport` for local fingerprints. If OAuth configuration changes, download updated configuration from the same Firebase project. [Google sign-in setup](https://firebase.google.com/docs/auth/android/google-signin)
3. Under **App Check**, register the debug token privately, and register Play Integrity with the release or Play app-signing SHA-256. Verify these builds before enabling Firestore enforcement. [Debug provider](https://firebase.google.com/docs/app-check/android/debug-provider) · [Play Integrity](https://firebase.google.com/docs/app-check/android/play-integrity-provider/)

## Data compatibility and rewards

Existing user documents, roles, balances and ledgers retain their paths. Tic Tac Toe continues to use the legacy `matchmaking/ticTacToe` slot so earlier clients can play it. Entries without `gameId` display as legacy Tic Tac Toe wins. New games have their own queue slots and share the single active session per account. Coin history uses a real-time first page and cursor-based older pages.

The Rules require a legal online victory for a 10-coin credit. If the winner makes the last move, the match, balance and ledger commit together. In Battleship the defender resolves the final shot. In Hero Duel or Dots & Boxes the player who is ahead can win on the other player’s last turn. In these cases the authenticated winner claims their own reward using the immutable result. The app can recover a pending claim by reopening online play.

Check-ins use an IST calendar day verified against Firestore time, with an atomic ledger and the rolling 1, 2, 3, 4, 5, 6, 10 coin cycle. XP is separate. Missions use immutable wallet events, once-per-period application receipts, and a separate once-per-mission XP receipt. Weekly objectives are clipped at quarter boundaries. Past quarter XP is immutable and determines the archived medal. A new quarter starts with zero XP and Bronze. An account that never claimed XP in a season has no archive entry for that season.

## Spark boundaries

Rules validate actions and coin/XP amounts. They cannot verify random mark assignment or distinguish deliberate losses, cooperating accounts and bots from competitive play. A Battleship defender can stop responding. Their opponent can close the expired match without a reward. The app handles expiration and season rollover when players use it. There is no background cleanup service, and match and receipt documents count toward Spark storage and operation quotas. Coins and XP have no monetary value.
