# Turnix referrals

Deploy only after approval. Release functions, the Firestore index and rules together. Verify Google Auth and App Check for the Play-distributed Turnix app. The Play Install Referrer API requires a Play Store installation to test attribution end to end. The manual onboarding code is available for eligible new accounts without install attribution.

The server accepts a code during the first 24 hours after Firebase Auth account creation. Codes are allocated lazily. Attribution is immutable. A verified draw or win counts as a completed match for both participants, with one qualifying match per distinct opponent and no credit for facing the inviter. Qualification in under 10 minutes or an existing repeated-pair signal flags the referral for administrative review.

Grant the Firebase Authentication custom claim `referralAdmin: true` only through a trusted Admin SDK session. Reviewers call `administerReferral` with `id` and `action` set to `approve` or `reject`. Neither participant may review their own referral. Approval changes the status and does not credit coins.

Leave `referralConfig/rewards.manualPayoutsEnabled` absent or false. After explicit production approval, a trusted operator may configure the manual payout gate and optional integer `amount` (defaults to 50). Deployment also requires explicit runtime opt-in via `TURNIX_ENABLE_REFERRAL_CREDIT=true`. Leave this variable unset until approval. Each credit requires a separate authenticated administrator request with `action: "credit"`. No scheduled or automatic payout runs. Never write referral ledger entries directly.

History requires the composite index on `referrals` for `referrerUid` ascending and `createdAt` descending. Invitees’ profile fields, opponent history, and fraud flags stay private. All referral reads in Android use callable projections.
