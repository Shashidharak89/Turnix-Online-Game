# Turnix local verification

Use Node 22, the Firebase CLI and Java 21 or later. From the project root run:

```sh
npm --prefix test ci
cd firebase
firebase emulators:exec --only firestore,database --project demo-turnix 'npm --prefix ../test test'
```

The tests create isolated Firebase Emulator accounts and data. They exercise real Firestore Security Rules with Google-provider claims, transaction contention, both outcomes of cancellation races, server deadlines, and the atomic wallet update. They do not sign in to Google or connect to `turnix-battle`.

Run `./gradlew :app:assembleDebug :app:compileReleaseKotlin :app:lintDebug :app:testDebugUnitTest` from the project root for the APK, release Kotlin, Android lint and local bot tests. Use the device checklist in [ACCEPTANCE.md](ACCEPTANCE.md) for Google OAuth, attestation and Android UI coverage.
