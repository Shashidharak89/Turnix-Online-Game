# Turnix floating UI delivery QA

## Build and tests

- `compileDebugKotlin`, `testDebugUnitTest`, `lintRelease`, `assembleDebug`, `assembleRelease`, and `bundleRelease` completed successfully.
- Android unit tests: 62 passed, 0 failed, 0 errors.
- Release lint: 0 errors and 26 warnings. The warnings are existing target/version notices, unused legacy resources, and density-folder advice; no new lint failure blocked the build.
- R8 minification and resource shrinking remain enabled.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`, 20,801,176 bytes.
- Release APK: `app/build/outputs/apk/release/app-release-unsigned.apk`, 3,581,573 bytes. The configured signing block is conditional, and this local build had no release key configured.
- Release AAB: `app/build/outputs/bundle/release/app-release.aab`, 7,538,028 bytes. It is unsigned in this workspace because the same release key was unavailable.
- Compared with the previous local release outputs, the APK grew by 248,592 bytes and the AAB by 295,069 bytes. Both are below the requested approximate 500 KB–1 MB increase.
- Existing version remains 1.1.7 / version code 7.

## Connected phone

- Device: Realme RMX3085, 1080 × 2400, 60 Hz.
- The updated debug package was installed with `adb install -r -t`; the existing app was not uninstalled and its data was not cleared.
- Light mode is selected and the phone was left on Turnix Home.
- The account stayed signed in. Its already-visible wallet and check-in state were not reset or edited.
- Verified dashboard, drawer, navigation, account pages and all six offline computer modes. Made local practice moves, including a Mini Battleship fleet placement and shot. These checks do not verify online matchmaking or protected server reward flows.
- Screenshot gallery: `index.html`. The gallery links to a three-way Home comparison with the supplied reference, prior installation, and updated device capture.
- There are 28 Light and 27 Dark screenshot states under `screenshots/after`. Missing states appear as pending in the gallery; it does not fabricate a screenshot for an unvisited or data-dependent state. Captures are local and git-ignored because the signed-in test account appears in some screens.

## Frame sample

Android `dumpsys gfxinfo ... framestats` was captured after the same short four-tap sequence used by the previous installed build. The phone reported a 16.67 ms refresh interval.

| Sample | Frames | Frame deadlines missed | p50 | p90 | p95 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Previous installation | 108 | 4 (3.70%) | 17 ms | 20 ms | 20 ms |
| Updated build | 99 | 10 (10.10%) | 23 ms | 32 ms | 38 ms |

This short sample includes navigation transitions and startup work, not a repeatable scrolling benchmark. It shows a frame-time regression in this sequence, so a smooth 60 FPS result is not established. Tap-to-visible latency and a sustained-scroll profile were not measured; the frame sample should not be read as either measurement.

## Scope limits

- Firebase, App Check, security rules, user data, game rules and backend reward code were not changed.
- Online matches, another account, referral payouts and server-confirmed rewards were not triggered.
- Production use of a signed release still requires the existing release signing properties/key to be supplied by the project owner. No signing key was generated or changed here.
