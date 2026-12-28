# Server-controlled progression rollout

Release the compatible Android build with the new callable Functions and owner-only Firestore progression rules. Old builds try to write mission progress and claim records directly. Those writes are denied by the new rules. Apply production changes only after approval.

The server keeps existing `seasons`, `missionClaims`, `missionProgress`, and ledger records. New verified check-ins and wins advance the three active mission windows inside their existing reward transactions. The existing ledger creation guards keep those updates idempotent. Existing processed counters and claims remain valid. Historical ledger entries without an existing progress receipt are not replayed or backfilled.

Weeks now run from Monday to Monday in IST. During a week that crosses a quarter boundary, the server includes previously recorded counters from the old partial-week document and checks its claim ID as well as the Monday claim ID. XP goes into the quarter of the verified claim. Unclaimed missions expire at the next period boundary.

The first archive read or eligible mission claim in a new quarter archives existing prior seasons with positive XP. Their existing season document becomes the medal record, one per season. Users with no XP recorded for a season receive no fabricated medal or activity. The new quarter starts at zero until its first XP award.

An eligible online victory or awarded check-in adds three Firestore writes and no extra reads or callable invocations for progression. In a warm quarter an eligible claim uses one callable, four reads and two writes. A quarter-spanning week may add two legacy compatibility reads. Archive rollover adds a bounded-to-the-user historical query, one write per newly archived season, and one checkpoint write. Archive reads and repeats do not change wallet balances or streaks.
