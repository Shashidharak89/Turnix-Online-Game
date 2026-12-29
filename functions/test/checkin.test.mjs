import assert from 'node:assert/strict';
import test from 'node:test';
import {initializeApp, deleteApp} from 'firebase-admin/app';
import {getFirestore} from 'firebase-admin/firestore';
import {checkInDay, cycleReward, nextStreak, checkInUser, processCheckIn} from '../lib/checkin.js';

test('server day rolls over at midnight IST and ignores request timestamps and targets', () => {
  const before = Date.parse('2026-12-27T18:29:59Z');
  assert.equal(checkInDay(before + 1000), checkInDay(before) + 1);
  const auth = {uid:'real', token:{firebase:{sign_in_provider:'google.com'}}};
  assert.equal(checkInUser({auth, app:{}, data:{uid:'forged', now:0, amount:1000}}), 'real');
  assert.throws(() => checkInUser({auth}), {code:'failed-precondition'});
  assert.throws(() => checkInUser({app:{}}), {code:'unauthenticated'});
  assert.throws(() => checkInUser({app:{},auth:{...auth,token:{firebase:{sign_in_provider:'anonymous'}}}}),
    {code:'permission-denied'});
});

test('all seven rewards total 31 and rollover preserves streak; gaps preserve the record', () => {
  const amounts = Array.from({length:7}, (_, i) => cycleReward(i+1).amount);
  assert.deepEqual(amounts, [1,2,3,4,5,6,10]);
  assert.equal(amounts.reduce((a,b) => a+b),31);
  assert.deepEqual(nextStreak(7,7,7,8), {current:8,longest:8});
  assert.deepEqual(cycleReward(8),{cycle:1,amount:1});
  assert.deepEqual(nextStreak(8,8,8,10),{current:1,longest:8});
});

test('emulator preserves legacy data and settles concurrent claims once',
  {skip: !process.env.FIRESTORE_EMULATOR_HOST}, async () => {
    const app = initializeApp({projectId:'demo-turnix'}, 'checkin-test');
    try {
      const db = getFirestore(app);
      const time = Date.parse('2026-12-27T18:30:00Z');
      const today = checkInDay(time);
      const users = db.collection('users');
      const profile = users.doc('daily-checkin-test');
      await profile.set({coins:0});
      const login = await processCheckIn(db, profile.id, false, time);
      assert.equal(login.loginStreak, 1);
      assert.equal(login.credited, false);
      assert.equal((await profile.get()).get('coins'),0);
      const first = await Promise.all([0,1,2].map(() => processCheckIn(db,profile.id,true,time)));
      assert.equal(first.filter(value => value.awarded).length, 1);
      for (let i=1; i<=7; i++) {
        const result = await processCheckIn(db,profile.id,true,time + i*86_400_000);
        assert.equal(result.amount,cycleReward(i+1).amount);
      }
      assert.equal((await profile.get()).get('coins'),32);
      const missed = await processCheckIn(db,profile.id,true,time+9*86_400_000);
      assert.equal(missed.cycle,1);
      assert.equal(missed.loginStreak,1);
      assert.equal(missed.longestLoginStreak,8);

      const legacy = users.doc('daily-legacy-test');
      await legacy.set({coins:120,lastCheckinDay:today,currentStreak:5,longestStreak:24});
      await legacy.collection('coinTransactions').doc(`checkin-${today}`).set({amount:5,type:'daily_checkin'});
      const migrated = await processCheckIn(db,legacy.id,true,time);
      assert.equal(migrated.awarded,false);
      assert.equal(migrated.loginStreak,5);
      assert.equal(migrated.longestLoginStreak,24);
      assert.equal((await legacy.get()).get('coins'),120);
      assert.equal((await processCheckIn(db,legacy.id,true,time+86_400_000)).amount,6);
      const loginOnly = await processCheckIn(db,legacy.id,false,time+2*86_400_000);
      assert.equal(loginOnly.loginStreak,7);
      const next = await processCheckIn(db,legacy.id,true,time+3*86_400_000);
      assert.equal(next.loginStreak,8);
      assert.equal(next.cycle,1);

      // Existing ledger entry with stale profile lastCheckinDay repairs profile without double payout.
      const stale = users.doc('daily-stale-profile-test');
      await stale.set({coins:50,lastCheckinDay:today-1,currentStreak:2,longestStreak:4});
      await stale.collection('coinTransactions').doc(`checkin-${today}`).set({amount:3,type:'daily_checkin'});
      const repaired = await processCheckIn(db,stale.id,true,time);
      assert.equal(repaired.awarded,false);
      assert.equal(repaired.credited,true);
      assert.equal(repaired.day,today);
      assert.equal((await stale.get()).get('coins'),50);
      assert.equal((await stale.get()).get('lastCheckinDay'),today);
    } finally { await deleteApp(app); }
  });
