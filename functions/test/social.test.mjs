import test, {after} from 'node:test';
import assert from 'node:assert/strict';
import {deleteApp, getApp} from 'firebase-admin/app';
import {getFirestore, Timestamp} from 'firebase-admin/firestore';
import {
  getPublicPlayer, findPublicPlayer, listFriends, listFriendRequests, sendFriendRequest, respondFriendRequest, removeFriend,
  blockPlayer, createPrivateRoom, joinPrivateRoom, setPrivateRoomReady,
  createFriendChallenge, respondFriendChallenge, requestRematch, respondRematch,
} from '../lib/index.js';

const enabled=Boolean(process.env.FIRESTORE_EMULATOR_HOST);
const actor=uid=>({auth:{uid,token:{firebase:{sign_in_provider:'google.com'}}},app:{appId:'test'}});
const call=(fn,uid,data={})=>fn.run({...actor(uid),data});
const db=()=>getFirestore();
after(async()=>{if(enabled)await deleteApp(getApp());});

async function profile(uid,name=uid){await db().doc(`users/${uid}`).set({coins:17,displayName:name,email:`${uid}@private.test`,photoUrl:'https://example.test/avatar.png'});}

test('public IDs persist and exact search exposes only public profile fields',{skip:!enabled},async()=>{
  await profile('social-a','Alpha'); await profile('social-b','Beta');
  const a=await call(getPublicPlayer,'social-a'); const b=await call(getPublicPlayer,'social-b');
  assert.match(a.playerId,/^[A-F0-9]{10}$/);
  assert.equal((await call(getPublicPlayer,'social-a')).playerId,a.playerId);
  const found=await call(findPublicPlayer,'social-a',{playerId:b.playerId});
  assert.deepEqual(Object.keys(found.card).sort(),['avatarUrl','playerId','rank','username']);
  assert.equal(found.card.username,'Beta');
  assert.equal(JSON.stringify(found).includes('social-b'),false);
});

test('friend requests are idempotent, accept once, remove and block',{skip:!enabled},async()=>{
  await profile('friend-a'); await profile('friend-b');
  const a=await call(getPublicPlayer,'friend-a'); const b=await call(getPublicPlayer,'friend-b');
  const sent=await Promise.all([0,1,2].map(()=>call(sendFriendRequest,'friend-a',{playerId:b.playerId})));
  assert.equal(new Set(sent.map(item=>item.requestId)).size,1);
  await assert.rejects(call(sendFriendRequest,'friend-b',{playerId:a.playerId}),{code:'already-exists'});
  assert.equal((await call(listFriendRequests,'friend-a')).outgoing.length,1);
  await call(respondFriendRequest,'friend-b',{requestId:sent[0].requestId,accept:true});
  assert.equal((await db().doc('friendships/friend-a/friends/friend-b').get()).exists,true);
  await assert.rejects(call(sendFriendRequest,'friend-a',{playerId:b.playerId}),{code:'already-exists'});
  await call(removeFriend,'friend-a',{playerId:b.playerId});
  await call(blockPlayer,'friend-a',{playerId:b.playerId});
  await assert.rejects(call(sendFriendRequest,'friend-b',{playerId:a.playerId}),{code:'permission-denied'});
});

test('friend directory pagination is bounded and stable',{skip:!enabled},async()=>{
  await profile('page-owner');
  for(let i=0;i<21;i++) {
    const uid=`page-friend-${i}`;
    await db().doc(`friendships/page-owner/friends/${uid}`).set({createdAt:Timestamp.fromMillis(1_700_000_000_000+i)});
    await db().doc(`publicPlayers/${uid}`).set({playerId:String(i).padStart(10,'0'),displayName:`Friend ${i}`,photoUrl:''});
  }
  const first=await call(listFriends,'page-owner',{limit:20});
  assert.equal(first.friends.length,20);assert.equal(first.hasMore,true);
  const second=await call(listFriends,'page-owner',{limit:20,beforeMillis:first.nextCursor.createdAt,beforeId:first.nextCursor.id});
  assert.equal(second.friends.length,1);assert.equal(second.hasMore,false);
  assert.equal(new Set([...first.friends,...second.friends].map(row=>row.username)).size,21);
});

test('private room serializes concurrent joins and starts a non-reward mode once',{skip:!enabled},async()=>{
  await profile('room-a'); await profile('room-b'); await profile('room-c');
  const created=await call(createPrivateRoom,'room-a',{game:'ticTacToe'});
  const publicRoom=(await db().doc(`privateRooms/${created.code}`).get()).data();
  assert.equal('hostUid' in publicRoom,false);
  assert.deepEqual(publicRoom.ready,{host:false,guest:false});
  const joins=await Promise.allSettled(['room-b','room-c'].map(uid=>call(joinPrivateRoom,uid,{code:created.code})));
  assert.equal(joins.filter(r=>r.status==='fulfilled').length,1);
  assert.equal(joins.filter(r=>r.status==='rejected').length,1);
  const guest=['room-b','room-c'][joins.findIndex(r=>r.status==='fulfilled')];
  const ready=await Promise.all([call(setPrivateRoomReady,'room-a',{code:created.code}),call(setPrivateRoomReady,guest,{code:created.code})]);
  const started=ready.find(r=>r.status==='active');
  assert.ok(started?.matchId);
  assert.equal((await db().doc(`onlineMatches/${started.matchId}`).get()).get('mode'),'private');
  await assert.rejects(call(joinPrivateRoom,'room-c',{code:created.code}),{code:'not-found'});
});

test('room, challenge and rematch expiry and duplicate completion are enforced',{skip:!enabled},async()=>{
  await profile('expiry-a'); await profile('expiry-b');
  const room=await call(createPrivateRoom,'expiry-a',{game:'connect_four'});
  await db().doc(`privateRooms/${room.code}`).update({expiresAt:Timestamp.fromMillis(Date.now()-1)});
  await assert.rejects(call(joinPrivateRoom,'expiry-b',{code:room.code}),{code:'deadline-exceeded'});
  const match=db().collection('onlineMatches').doc();
  await match.set({mode:'private',game:'ticTacToe',playerIds:['expiry-a','expiry-b'],status:'won',version:1});
  const request=await call(requestRematch,'expiry-a',{matchId:match.id});
  assert.equal(request.status,'pending');
  const [first,duplicate]=await Promise.all([
    call(respondRematch,'expiry-b',{matchId:match.id,accept:true}),
    call(respondRematch,'expiry-b',{matchId:match.id,accept:true}),
  ]);
  assert.equal(first.matchId,duplicate.matchId);
  assert.equal((await db().doc(`onlineMatches/${first.matchId}`).get()).get('mode'),'rematch');
});

test('friend challenge requires friendship and accepted match is non-rewarding',{skip:!enabled},async()=>{
  await profile('challenge-a'); await profile('challenge-b');
  await call(getPublicPlayer,'challenge-a'); const b=await call(getPublicPlayer,'challenge-b');
  await assert.rejects(call(createFriendChallenge,'challenge-a',{playerId:b.playerId,game:'hero_duel'}),{code:'permission-denied'});
  const req=await call(sendFriendRequest,'challenge-a',{playerId:b.playerId});
  await call(respondFriendRequest,'challenge-b',{requestId:req.requestId,accept:true});
  const challenge=await call(createFriendChallenge,'challenge-a',{playerId:b.playerId,game:'hero_duel'});
  const [accepted,retry]=await Promise.all([
    call(respondFriendChallenge,'challenge-b',{challengeId:challenge.challengeId,accept:true}),
    call(respondFriendChallenge,'challenge-b',{challengeId:challenge.challengeId,accept:true}),
  ]);
  assert.equal(accepted.matchId,retry.matchId);
  assert.equal((await db().doc(`onlineMatches/${accepted.matchId}`).get()).get('mode'),'challenge');
  await call(createFriendChallenge,'challenge-a',{playerId:b.playerId,game:'ticTacToe'});
  await call(createFriendChallenge,'challenge-a',{playerId:b.playerId,game:'connect_four'});
  await assert.rejects(call(createFriendChallenge,'challenge-a',{playerId:b.playerId,game:'number_duel'}),{code:'resource-exhausted'});
  await call(blockPlayer,'challenge-a',{playerId:b.playerId});
  await assert.rejects(call(createFriendChallenge,'challenge-a',{playerId:b.playerId,game:'ticTacToe'}),{code:'permission-denied'});
});
