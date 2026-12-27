# Turnix Android acceptance checks

Use two Google accounts and two Play-enabled devices or Android emulators. Register the build's fingerprints in Firebase and publish the checked-in rules to the intended test project before these checks. See the project README for Console setup.

- Sign in and cancel the account selector. Retry. Confirm both new profiles have role `user` and zero coins. Sign out and verify the account chooser and session behavior on the next launch.
- Open each page using the drawer, bottom tabs, and system Back. Check scrolling at large font sizes and in landscape. Toggle vibration, restart the app and verify the setting persists.
- Start computer practice, play a win, draw or loss, then restart and leave while the computer is thinking. Check that the wallet has no new entries.
- Pair two online accounts, verify opposite marks and X first, and confirm each legal move appears on both phones. Background and reconnect one phone during an active turn.
- Complete a line win. Verify one +10 ledger entry and balance increase for the winner, and no entry for the loser. Sign out, sign back in, and verify that the balance and role are preserved.
- Complete a draw, let a turn expire, and explicitly leave a match. Confirm neither wallet changes. Confirm a new match can start after each result.
- Cancel a search, cancel during pairing, and let a 90-second search expire. Retry with both accounts. Disconnect while looking for a match or placing a move and confirm the UI recovers or shows an error.
- Verify App Check requests with a registered debug token and with a Play Integrity release build before enabling Firestore enforcement.
