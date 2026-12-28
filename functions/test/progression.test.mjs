import test from 'node:test';
import assert from 'node:assert/strict';
import {initializeApp, deleteApp} from 'firebase-admin/app';
import {getFirestore} from 'firebase-admin/firestore';
import {rankFor, thresholds, ranks, missionWindow, seasonFor, recordMissionEvent,
  missionList, claimMissionXp, archiveSeasons} from '../lib/progression.js';
import {checkInDay} from '../lib/checkin.js';

const now = Date.parse('2026-03-31T18:30:00Z');
const today = checkInDay(now);
const daily = missionWindow('d', today);

test('IST boundaries and all medal thresholds', () => {
  assert.equal(checkInDay(now-1),today-1);
  assert.equal(seasonFor(today-1),'2026-Q1');
  assert.equal(seasonFor(today),'2026-Q2');
  assert.equal(missionWindow('m',today).start,today);
  assert.equal(daily.end,today+1);
  assert.equal(missionWindow('w',today).start,today-2);
  assert.equal(missionWindow('w',today).id,missionWindow('w',today-1).id);
  assert.notEqual(missionWindow('w',today+5).id,missionWindow('w',today).id);
  thresholds.forEach((xp,i) => {
    assert.equal(rankFor(xp),ranks[i]);
    if(i) assert.equal(rankFor(xp-1),ranks[i-1]);
  });
});

test('missions derive counts and XP from check-ins, total and distinct wins', () => {
  const progress = {days:5, wins:[1,0,1,0,0,0], game1:1};
  assert.deepEqual(missionList('d',1,progress).map(m=>[m.count,m.target,m.xp]),[[5,1,20],[3,3,60],[1,1,30]]);
  assert.deepEqual(missionList('w',7,progress).map(m=>m.count),[3,5,3]);
  assert.deepEqual(missionList('m',30,progress).map(m=>m.xp),[500,400,300]);
});

test('emulator claims once, archives legacy seasons and preserves the wallet and streak',
  {skip: !process.env.FIRESTORE_EMULATOR_HOST}, async () => {
    const app = initializeApp({projectId:'demo-turnix'}, 'progression-test');
    try {
      const db = getFirestore(app);
      const user = db.doc('users/mission-test');
      await user.set({coins:123,loginStreak:8,longestLoginStreak:20});
      await user.collection('seasons').doc('2025-Q2').set({xp:500});
      await user.collection('seasons').doc('2026-Q1').set({xp:1500});
      await user.collection('seasons').doc('2026-Q2').set({xp:490});
      await assert.rejects(claimMissionXp(db,user.id,'d',daily.id,0,now),{code:'failed-precondition'});
      await db.runTransaction(async tx => {
        recordMissionEvent(tx,user,now);
        recordMissionEvent(tx,user,now,'connect_four');
      });
      const record = await user.collection('missionProgress').doc(daily.id).get();
      assert.equal(record.get('days'),1);
      assert.equal(record.get('game1'),1);
      const results = await Promise.all([0,1,2].map(() => claimMissionXp(db,user.id,'d',daily.id,0,now)));
      assert.equal(results.filter(r=>r.awarded).length,1);
      assert.equal(results.find(r=>r.awarded).rankUp,true);
      assert.equal((await user.collection('seasons').doc('2026-Q2').get()).get('xp'),510);
      assert.equal((await user.collection('seasons').doc('2026-Q1').get()).get('medal'),'Gold');
      assert.equal((await user.collection('seasons').doc('2025-Q2').get()).get('medal'),'Silver');
      const previous = (await user.collection('seasons').doc('2025-Q2').get()).get('archivedAt');
      await archiveSeasons(db,user.id,now);
      assert.equal((await user.collection('seasons').doc('2025-Q2').get()).get('archivedAt').toMillis(),previous.toMillis());
      assert.equal((await user.collection('seasons').doc('2025-Q3').get()).exists,false);
      assert.deepEqual((await user.get()).data(),{coins:123,loginStreak:8,longestLoginStreak:20});
      await assert.rejects(claimMissionXp(db,user.id,'d',daily.id,2,now+86_400_000),{code:'failed-precondition'});
      const legacy = `w-${today}`;
      const weekly = missionWindow('w',today);
      await user.collection('missionClaims').doc(`${legacy}-0`).set({xp:180});
      assert.deepEqual(await claimMissionXp(db,user.id,'w',weekly.id,0,now),{awarded:false,xp:180});
    } finally { await deleteApp(app); }
  });
