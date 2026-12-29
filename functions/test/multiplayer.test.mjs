import test, {after} from 'node:test';
import {deleteApp, getApp} from 'firebase-admin/app';
import assert from 'node:assert/strict';
import {getFirestore} from 'firebase-admin/firestore';
import {getDatabase} from 'firebase-admin/database';
import {randomUUID} from 'node:crypto';
import {
  createOnlineMatch, cancelOnlineSearch, submitOnlineMove, placeOnlineFleet,
  leaveOnlineMatch, mirrorOnlineMatch, onOnlineMatchFinalized,
} from '../lib/index.js';
import {enforceRequestLimit} from '../lib/security.js';

const enabled = Boolean(process.env.FIRESTORE_EMULATOR_HOST && process.env.FIREBASE_DATABASE_EMULATOR_HOST);
const actor = uid => ({auth:{uid,token:{firebase:{sign_in_provider:'google.com'}}},app:{appId:'test'}});
const call = (fn, uid, data = {}) => fn.run({...actor(uid),data});
const id = () => randomUUID().replaceAll('-','');
const db = () => getFirestore();
after(async () => {
  if (enabled) getDatabase().goOffline();
  await deleteApp(getApp());
});

async function players() {
  const pair = [id(), id()];
  await Promise.all(pair.map(uid => db().doc(`users/${uid}`).set({coins:0,displayName:'Test player'})));
  return pair;
}

const cases = [
  ['ticTacToe',[0,3,1,4,2],'won'],
  ['connect_four',[0,1,0,1,0,1,0],'won'],
  ['hero_duel',Array(11).fill(0),'won'],
  ['number_duel',[4,4,4,4,4,1],'won'],
  ['dots_and_boxes',Array.from({length:12},(_,i)=>i),'draw'],
  ['mini_battleship',[8,15,9,14,12,13,13],'won'],
];

test('all six games pass callable matchmaking, moves, settlement and mirror replay', {skip:!enabled}, async () => {
  for (const [game, actions, status] of cases) {
    const pair = await players();
    const joins = await Promise.all(pair.map(uid => call(createOnlineMatch,uid,{game})));
    const matchId = joins.find(result => result.state === 'matched').matchId;
    const ref = db().doc(`onlineMatches/${matchId}`);
    const initial = await ref.get();
    const order = initial.get('playerIds');
    assert.equal((await call(createOnlineMatch,order[0],{game})).matchId,matchId);
    if (game === 'mini_battleship') {
      await Promise.all(order.map((uid,side) => call(placeOnlineFleet,uid,
        {matchId,cells:side===0?[0,1,4,5]:[8,9,12,13]})));
    }
    await assert.rejects(call(submitOnlineMove,id(),{matchId,sequence:1,action:actions[0]}),{code:'permission-denied'});
    await assert.rejects(call(submitOnlineMove,order[1],{matchId,sequence:1,action:actions[0]}),{code:'failed-precondition'});
    for (const [i,action] of actions.entries()) {
      const uid = order[i%2];
      const request = {matchId,sequence:i+1,action};
      await call(submitOnlineMove,uid,request);
      if (i === actions.length-1) await call(submitOnlineMove,uid,request);
    }
    const terminal = await ref.get();
    assert.equal(terminal.get('status'),status);
    const winner = terminal.get('reward.winnerUid');
    for (const uid of pair) {
      const reward = await call(onOnlineMatchFinalized,uid,{matchId});
      assert.equal(reward.amount,uid===winner?10:0);
      const profile = await db().doc(`users/${uid}`).get();
      assert.equal(profile.get('coins'),uid===winner?10:0);
      if (uid === winner) {
        assert.equal((await db().doc(`leaderboards/all/players/${uid}`).get()).get('wins'),1);
        const missions = await profile.ref.collection('missionProgress').get();
        assert.equal(missions.size,3);
      }
    }
    await mirrorOnlineMatch.run({params:{id:matchId},data:{after:terminal}});
    await mirrorOnlineMatch.run({params:{id:matchId},data:{after:initial}});
    const mirror = (await getDatabase().ref(`authoritativeMatches/${matchId}`).get()).val();
    assert.equal(mirror.version,terminal.get('version'));
    assert.equal(mirror.status,status);
    assert.equal(mirror.moves,undefined);
    assert.equal(mirror.fleets,undefined);
  }
});

test('cancellation, abandonment, authentication and request limits', {skip:!enabled}, async () => {
  const [a,b] = await players();
  await assert.rejects(createOnlineMatch.run({data:{game:'ticTacToe'}}),{code:'unauthenticated'});
  await assert.rejects(createOnlineMatch.run({auth:actor(a).auth,data:{game:'ticTacToe'}}),{code:'failed-precondition'});
  await call(createOnlineMatch,a,{game:'ticTacToe'});
  assert.equal((await call(cancelOnlineSearch,a)).state,'idle');
  assert.equal((await call(createOnlineMatch,b,{game:'ticTacToe'})).state,'waiting');
  const {matchId} = await call(createOnlineMatch,a,{game:'ticTacToe'});
  await call(leaveOnlineMatch,b,{matchId});
  await assert.rejects(call(onOnlineMatchFinalized,a,{matchId}),{code:'failed-precondition'});
  process.env.TURNIX_LIMIT_ECONOMY = '2';
  try {
    const uid = id();
    const attempts = await Promise.allSettled(Array.from({length:3}, () => enforceRequestLimit(uid,'economy',60_000)));
    assert.equal(attempts.filter(result=>result.status==='fulfilled').length,2);
    assert.equal(attempts.find(result=>result.status==='rejected').reason.code,'resource-exhausted');
    await enforceRequestLimit(uid,'economy',120_000);
  } finally { delete process.env.TURNIX_LIMIT_ECONOMY; }
});

test('verified draws against three different opponents qualify a referral once', {skip:!enabled}, async () => {
  const [invitee, inviter] = await players();
  const referral = db().doc(`referrals/${invitee}`);
  await referral.set({referredUid:invitee,referrerUid:inviter,status:'pending',progress:0,
    opponents:[],createdAt:new Date(Date.now()-20*60_000)});
  for (let count=1; count<=3; count++) {
    const [other] = await players();
    await call(createOnlineMatch,invitee,{game:'ticTacToe'});
    const {matchId} = await call(createOnlineMatch,other,{game:'ticTacToe'});
    const order = (await db().doc(`onlineMatches/${matchId}`).get()).get('playerIds');
    const moves = [0,1,2,4,3,5,7,6,8];
    for (const [index,action] of moves.entries()) {
      await call(submitOnlineMove,order[index%2],{matchId,sequence:index+1,action});
    }
    await call(onOnlineMatchFinalized,invitee,{matchId});
    assert.equal((await referral.get()).get('progress'),count);
  }
  assert.equal((await referral.get()).get('status'),'qualified');
  assert.equal((await db().doc(`users/${invitee}`).get()).get('coins'),0);
  assert.equal((await db().doc(`users/${inviter}`).get()).get('coins'),0);
});
