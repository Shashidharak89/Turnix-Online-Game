# Turnix pre-production guide

Production project ID from the Android configuration is `turnix-battle`. Package ID is `com.shashidharak.turnix`. Firestore and Realtime Database are both in `asia-southeast1`. The un-deployed callable implementation and Android clients are prepared for `asia-southeast1` so match reads, writes, and RTDB mirroring stay co-located. This is a Tier 2 Functions region, so compare the staging latency and cost with `us-central1`. A client build pinned to `us-central1` will not call the new regional endpoint; use a closed testing rollout before production.

## What changed

- All sensitive callable handlers verify the authenticated Google user and App Check. Administration verifies the token claim plus current Admin Auth record and rejects disabled admins and self-review.
- Shared Firestore request windows cap account actions across Functions instances. Defaults per UTC minute are matchmaking 12, gameplay 90, economy 24, referrals 20. Configure with `TURNIX_LIMIT_MATCHMAKING`, `TURNIX_LIMIT_GAMEPLAY`, `TURNIX_LIMIT_ECONOMY`, and `TURNIX_LIMIT_REFERRALS`; allowed values are 1–300. Rejected gameplay operations still consume accepted request quota. A fixed-window boundary permits short bursts and these limits do not link related accounts.
- Firestore denies all legacy matchmaking writes, retains participant-only historical match reads, and denies direct trusted-data changes. RTDB remains participant-read and server-write only. Playable matches use bounded move logs; abandoned matches pay nothing. Mirror updates are version guarded and retry independently from the wallet transaction.
- Android suspends match and matchmaking listeners when stopped, resumes with the last board marked cached, and waits for a confirmed Firestore connection to re-enable cold-start moves. Firestore remains subscribed as the authoritative fallback while viewing a match. Profile and wallet listening still follows the authenticated ViewModel. Avatars are host-restricted, downsampled and held in a bounded memory cache.
- Payouts require both the protected Firestore gate and `TURNIX_ENABLE_REFERRAL_CREDIT=true`, plus an independent administrator. Leave both gates off. No gift-card service is present.

## Staging and verification

Use Node 22 and the checked-in lockfile. The root Firebase config includes build hooks, functions runtime, rules, indexes and emulator ports. The nested config is retained for older local rules commands.

```bash
npm --prefix functions ci --engine-strict
npm --prefix test ci
npm --prefix functions run build
firebase --config firebase.json --project demo-turnix emulators:exec --only firestore,database,auth   'npm --prefix functions test && npm --prefix test test'
./gradlew compileDebugKotlin testDebugUnitTest lintDebug assembleDebug
./gradlew signingReport
```

The callable integration suite uses server handlers against isolated Firebase emulators. This verifies transaction behavior, participant checks and mirror ordering, but does not verify production App Check tokens, Google OAuth, or real device latency.

In a separate Firebase staging project, register the Turnix package and use a staging-specific Android Firebase configuration in a separate build workspace. Confirm the staging APK sends traffic only to staging. Run these checks on two devices:

- Sign into two different Google accounts. Verify a debug build uses a registered staging debug token and a Play-distributed release uses Play Integrity. A missing or invalid token must fail.
- Pair, move, finish and rematch in each of the six games. Swap winner and first player. In Battleship verify both placements remain private and only shot results are shared.
- Cancel while the other player joins, reconnect to an active match, switch networks, background and restore, and kill/reopen the app. Interrupt a terminal move, then retry it. Confirm the board never rolls back and the winner receives exactly one 10-coin ledger entry.
- Recheck wallet, rankings and mission counts on both devices. Verify draws and forfeits produce no coins. Claim check-in and XP from two sessions, test IST day and quarter transitions, then verify preserved balances and archived medals.
- Test a Play-installed referral link with a fresh account plus manual entry. Verify payout credit remains disabled. Check offline/error/retry states, animation settings, dark and light layouts, and profile cache isolation after sign-out.
- Profile startup, frame timing and memory on a budget Android device. Check foreground/background listener counts and measure RTDB traffic before raising rollout allocation.

## Console checklist

1. Authenticate with `firebase login`; run `firebase projects:list` and verify the exact ID. Use explicit `--project` on every command. In Cloud Console confirm billing and budgets with notifications, and validate least-privilege deployer and runtime identities.
2. Verify Firebase Auth Google provider, authorized OAuth configuration, Firestore and RTDB locations and rules. Confirm Cloud Functions v2, Cloud Run, Cloud Build, Artifact Registry and Eventarc dependencies, including Pub/Sub and Cloud Logging where used by event delivery. Check quota and regional placement.
3. Register Android debug SHA-1 and SHA-256 only for appropriate test builds. Register the Play App Signing certificate fingerprints for the distributed release and the relevant separately installed release certificate where applicable. Confirm the Web OAuth client for Google credential sign-in in the environment-specific config.
4. Link the Play Integrity project, register the release app for App Check, and validate metrics on staging. Register debug tokens only in staging and revoke leaked or obsolete tokens. Gradually enforce Firestore/RTDB App Check after legitimate traffic is confirmed. Existing callable enforcement applies immediately when deployed.
5. Grant `referralAdmin` only through authorized Firebase Admin SDK operations. Review existing claims and tests for removed claims after revocation. Keep `referralConfig/rewards.manualPayoutsEnabled` absent or false. Verify the runtime environment has no enabled `TURNIX_ENABLE_REFERRAL_CREDIT`.
6. Configure Firestore TTL on collection group `windows`, field `expiresAt` and collection group `onlineSessions`, field `purgeAfter`. Only request windows and unmatched sessions carry these fields. TTL deletes are delayed and chargeable. Do not set TTL on wallets, ledger, leaderboard, seasons, medals or referrals. Raw match histories and mirrors currently have no automatic expiry. Before adding retention, design a tombstone-aware, export-first process for old terminal matches so delayed mirror events cannot recreate deleted state.
7. Wait for indexes to reach Ready. Monitor App Check rejection, request limit errors, settlement errors, transaction retries, Eventarc lag and app crashes. Billing alerts are notifications, not spending caps.

## Approved deployment sequence

Run the sequence on staging first. Production requires explicit approval and signed-off two-device results. Keep exports and the previous tested release commit before changing rules or Functions. The exports incur storage and operations.

```bash
firebase login
firebase projects:list
# Use the staging project first. Replace only after production approval.
TARGET=your-turnix-staging-project-id
firebase --config firebase.json deploy --project "$TARGET" --only firestore:indexes
# Confirm required indexes are Ready before starting the compatibility cutover.
firebase --config firebase.json deploy --project "$TARGET" --only functions
firebase --config firebase.json deploy --project "$TARGET" --only firestore:rules,database
firebase functions:artifacts:setpolicy --days 7 --location asia-southeast1 --project "$TARGET"
```

Before production cutover, export Firestore to an approved same-location Cloud Storage bucket with `gcloud firestore export gs://APPROVED_BUCKET/turnix-PREPROD --project turnix-battle` and take an authenticated RTDB backup through the configured backup workflow. Verify restoration of a sample in staging. Keep the referral gate off and protect backup access. Publish the compatible app to a closed track first, finish migration checks, then coordinate production rollout with enforcement. Older builds cannot write matches, rewards, check-ins or XP under the new rules. Let old active matches drain. If necessary, use a maintenance window between backend cutover and compatible Play rollout.

**Rollback:** Halt Play rollout, keep payout disabled, and redeploy the previous known-good *compatible* Functions/rules from a reviewed ref using explicit project flags. Do not restore client wallet or XP write access to revive old builds. Do not overwrite the live database with an old export to roll back code. For data repair, reconcile immutable ledger entries against affected wallet records in staging, then approve a targeted production repair separately.

Official references: [Firebase Functions deployment and artifact retention](https://firebase.google.com/docs/functions/manage-functions), [Play Integrity configuration](https://firebase.google.com/docs/app-check/android/play-integrity-provider), [App Check enforcement](https://firebase.google.com/docs/app-check/enable-enforcement), [Firebase Functions prerequisites](https://firebase.google.com/docs/functions/get-started).

## Usage model (planning estimate, not a benchmark or price quote)

Assume per DAU per day: 0.6 global matches (1.2 participant sessions), 12 moves per match, one sixth Battleship, one daily status call, 60% claim rate, 40% one XP claim, 20% one referral action and 20% a queue cancellation. Round to 12 callable and 8 mirror invocations per DAU. Assume 250 ms per callable and 100 ms per mirror, provisioned 1 vCPU and 256 MiB, with no concurrency discount. Firestore estimates include the rate-counter transaction, both listeners, reward/progression writes and sampled ranking/history reads, averaging 80 reads and 37 writes. Aggregation, repeated opens and long games increase costs. Model 24 KB of RTDB downloads and 20 KB Functions cross-region transfer per DAU. Gross added storage model is 6 KB/day in Firestore, including index and ledger overhead, and 1 KB/day in RTDB. The storage column shows 30 days of gross growth (Firestore / RTDB), not a retention cap. Compute GB-s uses 0.25 GiB provisioned memory.

| DAU | Functions requests/day | vCPU-s / GiB-s per day | Firestore reads / writes per day | RTDB downloads/day | Functions networking/day | 30-day storage growth |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 2,000 | 380 / 95 | 8,000 / 3,700 | 2.4 MB | 2 MB | 18 / 3 MB |
| 500 | 10,000 | 1,900 / 475 | 40,000 / 18,500 | 12 MB | 10 MB | 90 / 15 MB |
| 1,000 | 20,000 | 3,800 / 950 | 80,000 / 37,000 | 24 MB | 20 MB | 180 / 30 MB |
| 5,000 | 100,000 | 19,000 / 4,750 | 400,000 / 185,000 | 120 MB | 100 MB | 900 / 150 MB |
| 10,000 | 200,000 | 38,000 / 9,500 | 800,000 / 370,000 | 240 MB | 200 MB | 1,800 / 300 MB |

Cold starts, retries, TTL deletes, index scans, logs, backup retention, billing-region rates and cross-region Firestore traffic are additional. The 250 ms and 100 ms timing inputs are assumptions. Compare staging measurements with this model before setting budgets. Costs scale with completed moves more than DAU. No fixed instance count is guaranteed under bursts; monitor queue contention and request rejections.

## Release blockers and residual risks

A full release still needs production-like App Check, Play distribution, region/event delivery, two-device gameplay and budget-device profiling. Fixed-window per-account limits and pair review flags cannot detect every coordinated match or identify people who control multiple accounts. Pair flags are review signals, not automatic punishments. Weekly and quarterly rank paths remain separate from leaderboard standings. Dependency/SDK upgrade notices are tracked separately from this review and require their own compatibility pass.

## Local review results

The isolated Firestore, RTDB and Auth emulator pass covered 24 Functions tests and 4 current security-rule tests. It included all six callable game flows, mirror replay, a complete three-opponent referral qualification, concurrent settlement, calendar boundaries and legacy claim preservation. The stale test suite for client-authored legacy matches was replaced with tests that expect those writes to be denied. The APK's Android tests passed (18 tests). Lint reported zero errors and 15 warnings (12 dependency, toolchain or target-SDK notices, plus 3 unused design assets). The Node 22 production dependency audit returned zero known vulnerabilities after pinning the patched UUID version. Run the audit again at release because advisories change. ADB listed no connected devices, so startup, frame timing, Play App Check and two-device testing remain release gates.

Android cloud backup and device transfer exclude private app stores, including Firebase local cache and preferences. Account data remains in Firebase.
