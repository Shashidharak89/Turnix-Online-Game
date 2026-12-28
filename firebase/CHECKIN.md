# Daily check-in and login streak migration

Deploy the new authenticated, App Check enforced callables and updated Firestore rules in the approved release. Older builds submit daily rewards directly to Firestore and lose that capability when the new rules take effect. Publish the compatible Android build before enforcing the new rules. A wallet balance and existing check-in ledger entries are retained.

The check-in path remains `users/{uid}/coinTransactions/checkin-{IST epoch day}`. Existing same-day profile markers and ledger entries both prevent a second payout. On the first tracked login, the service initializes the login streak and record from the legacy check-in streak fields. It does not create historic login events. Opening the app once per eligible day records a login, while claiming the reward is a separate action. A missed login resets the login streak. A missed check-in resets the reward cycle even when the user logged in.

On a normally active day the first login costs one callable, one profile read and one profile write. A subsequent successful claim costs one callable, two reads and two writes. If the claim records the first login, both updates share one profile write. Opening again with a valid same-day cache makes no daily callable. These figures exclude existing profile listeners, season reads, and the check-in history read when viewing Streak.
