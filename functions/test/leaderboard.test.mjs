import test from 'node:test';
import assert from 'node:assert/strict';
import {initializeApp, deleteApp} from 'firebase-admin/app';
import {getFirestore} from 'firebase-admin/firestore';
import {leaderboardPeriods} from '../lib/leaderboard.js';

test('IST midnight starts each day, Monday week and calendar quarter', () => {
  const periods = timestamp => leaderboardPeriods(Date.parse(timestamp));
  assert.deepEqual(periods('2026-03-29T18:29:59Z'), {
    today:'day-2026-03-29', week:'week-2026-03-23', quarter:'quarter-2026-Q1', all:'all',
  });
  assert.equal(periods('2026-03-29T18:30:00Z').week, 'week-2026-03-30');
  assert.equal(periods('2026-03-31T18:29:59Z').quarter, 'quarter-2026-Q1');
  assert.equal(periods('2026-03-31T18:30:00Z').quarter, 'quarter-2026-Q2');
  assert.equal(periods('2026-12-31T18:30:00Z').quarter, 'quarter-2027-Q1');
});

test('Firestore returns empty rankings and 20-row pages with consistent tie-breaking',
  {skip: !process.env.FIRESTORE_EMULATOR_HOST}, async () => {
    const app = initializeApp({projectId:'demo-turnix'}, 'leaderboard-test');
    try {
      const db = getFirestore(app);
      const collection = db.collection('leaderboards').doc('pagination-test').collection('players');
      const sorted = collection.orderBy('wins','desc').orderBy('uid','asc');
      assert.equal((await sorted.limit(20).get()).size, 0);
      const batch = db.batch();
      for (let i = 24; i >= 0; i--) {
        const uid = 'player-' + String(i).padStart(2, '0');
        batch.set(collection.doc(uid), {uid, wins: i === 24 ? 2 : 1});
      }
      await batch.commit();
      const page = await sorted.limit(20).get();
      const last = page.docs.at(-1);
      assert.equal(page.size, 20);
      assert.equal(page.docs[0].id, 'player-24');
      assert.equal(page.docs[1].id, 'player-00');
      assert.equal((await sorted.endBefore(last.get('wins'), last.id).count().get()).data().count, 19);
      const next = await sorted.startAfter(last.get('wins'), last.id).limit(20).get();
      assert.equal(next.size, 5);
      assert.equal(next.docs[0].id, 'player-19');
    } finally {
      await deleteApp(app);
    }
  });
