import test from 'node:test';
import assert from 'node:assert/strict';
import {initializeApp} from 'firebase-admin/app';
import {getFirestore} from 'firebase-admin/firestore';
import {leaderboardPeriods} from '../lib/leaderboard.js';
import {verifiedResult, settleReward} from '../lib/rewards.js';

const players = ['reward-alice', 'reward-bob'];
const actions = values => values.map((action, i) => ({action, sequence:i+1, uid:players[i%2]}));
const victory = actions([0,3,1,4,2]);
const draw = actions([0,1,2,4,3,5,7,6,8]);
const data = {protocolVersion:1, mode:'random', game:'ticTacToe', status:'won', playerIds:players, moves:victory};
const snapshot = changes => ({get: key => ({...data, ...changes})[key]});

test('verified result uses replay and distinguishes draws and losses', () => {
  assert.equal(verifiedResult(snapshot({winnerUid:players[1]}), players[1], victory).winnerUid, players[0]);
  assert.equal(verifiedResult(snapshot({status:'draw'}), players[0], draw).winnerUid, null);
});

test('rejects incomplete, unauthorized, invalid, legacy and forfeit outcomes', () => {
  assert.throws(() => verifiedResult(snapshot(), 'outsider', victory), {code:'permission-denied'});
  for (const status of ['abandoned','expired','cancelled']) {
    assert.throws(() => verifiedResult(snapshot({status}), players[0], victory), {code:'failed-precondition'});
  }
  assert.throws(() => verifiedResult(snapshot({protocolVersion:undefined}), players[0], victory), {code:'failed-precondition'});
  assert.throws(() => verifiedResult(snapshot(), players[0], victory.slice(0,4)), {code:'failed-precondition'});
  assert.throws(() => verifiedResult(snapshot(), players[0], actions([0,0])), /Cell unavailable/);
  assert.throws(() => verifiedResult(snapshot({mode:'private'}), players[0], victory), {code:'failed-precondition'});
  assert.throws(() => verifiedResult(snapshot({mode:'challenge'}), players[0], victory), {code:'failed-precondition'});
  assert.throws(() => verifiedResult(snapshot({mode:'rematch'}), players[0], victory), {code:'failed-precondition'});
});

test('emulator concurrently settles exactly one reward and never creates a draw entry',
  {skip: !process.env.FIRESTORE_EMULATOR_HOST}, async () => {
    const app = initializeApp({projectId:'demo-turnix'});
    const db = getFirestore(app);
    const match = db.collection('onlineMatches').doc();
    const wallet = db.doc(`users/${players[0]}`);
    await wallet.set({coins:12});
    await match.set(data);
    const completedAt = Date.parse("2026-03-31T18:30:00Z");
    const settle = (ref, uid) => db.runTransaction(async tx => {
      const snap = await tx.get(ref);
      return settleReward(tx, snap, uid, snap.get('moves'), undefined, completedAt);
    });
    await Promise.all(players.map(uid => settle(match, uid)));
    await settle(match, players[0]);
    assert.equal((await wallet.get()).get('coins'), 22);
    assert.equal((await wallet.get()).get('verifiedOnlineWins'), 1);
    assert.equal((await wallet.collection('coinTransactions').doc(`online-${match.id}`).get()).get('amount'), 10);
    assert.deepEqual((await match.get()).get('reward'), {winnerUid:players[0], amount:10});
    for (const period of Object.values(leaderboardPeriods(completedAt))) {
      const entry = await db.doc(`leaderboards/${period}/players/${players[0]}`).get();
      assert.equal(entry.get('wins'), 1);
      assert.equal((await db.doc(`leaderboards/${period}/players/${players[1]}`).get()).exists, false);
    }
    const drawnMatch = db.collection('onlineMatches').doc();
    await drawnMatch.set({...data, status:'draw', moves:draw});
    assert.deepEqual(await settle(drawnMatch, players[0]), {winnerUid:null, amount:0});
    assert.equal((await wallet.collection('coinTransactions').doc(`online-${drawnMatch.id}`).get()).exists, false);
    assert.equal((await db.doc(`leaderboards/all/players/${players[0]}`).get()).get('wins'), 1);
    const moreMatches = await Promise.all(Array.from({length:4}, async () => {
      const ref = db.collection('onlineMatches').doc();
      await ref.set(data);
      return ref;
    }));
    await Promise.all(moreMatches.slice(0,2).map(ref => settle(ref, players[0])));
    for (const ref of moreMatches.slice(2)) await settle(ref, players[1]);
    assert.equal((await db.doc(`leaderboards/all/players/${players[0]}`).get()).get('wins'), 5);
    const day = leaderboardPeriods(completedAt).today;
    const pair = await db.doc(`leaderboardPairReview/${day}/${players[0]}/${players[1]}`).get();
    assert.equal(pair.get('review'), true);
    assert.equal(pair.get('completedWins'), 5);
  });
