import {randomBytes, createHash} from 'node:crypto';
import {FieldPath, FieldValue, Timestamp, getFirestore, type Transaction} from 'firebase-admin/firestore';
import {getMessaging} from 'firebase-admin/messaging';
import {getAuth} from 'firebase-admin/auth';
import {HttpsError, onCall} from 'firebase-functions/v2/https';
import {callableOptions, guardedCaller} from './security.js';
import {games, replay, type Game} from './games.js';

const db = getFirestore();
const matches = db.collection('onlineMatches');
const ids = db.collection('publicPlayerIds');
const social = callableOptions;
const playerId = (value: unknown) => {
  if (typeof value !== 'string' || !/^[A-F0-9]{10}$/.test(value.trim().toUpperCase()))
    throw new HttpsError('invalid-argument', 'Enter a valid player ID');
  return value.trim().toUpperCase();
};
const gameId = (value: unknown): Game => {
  const game = (value === 'tic_tac_toe' ? 'ticTacToe' : value) as Game;
  if (!games.includes(game)) throw new HttpsError('invalid-argument', 'Unsupported game');
  return game;
};
const inviteId = (value: unknown) => {
  if (typeof value !== 'string' || !/^[A-Za-z0-9_-]{8,128}$/.test(value))
    throw new HttpsError('invalid-argument', 'Invalid invitation ID');
  return value;
};
const cleanName = (value: unknown) => typeof value === 'string' ? value.slice(0, 48) : 'Player';
const codeChars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const roomCode = () => Array.from(randomBytes(6), byte => codeChars[byte % codeChars.length]).join('');
const requestKey = (a: string, b: string) => createHash('sha256').update(`${a}\0${b}`).digest('hex').slice(0, 32);
const friendRef = (uid: string, other: string) => db.doc(`friendships/${uid}/friends/${other}`);
const blockRef = (uid: string, other: string) => db.doc(`blocks/${uid}/players/${other}`);
const inboxRef = (uid: string, id: string) => db.doc(`friendInbox/${uid}/items/${id}`);
const challengeInboxRef = (uid: string, id: string) => db.doc(`challengeInbox/${uid}/items/${id}`);
const noticeRef = (uid: string) => db.collection(`notifications/${uid}/items`).doc();
const notificationExpiry = () => Timestamp.fromMillis(Date.now()+90*86_400_000);
const blocked = async (tx: Transaction, a: string, b: string) => {
  const [ab, ba] = await tx.getAll(blockRef(a, b), blockRef(b, a));
  return ab.exists || ba.exists;
};

async function userCard(uid: string) {
  const user = await db.doc(`publicPlayers/${uid}`).get();
  if (!user.exists) return null;
  const season = user.get('seasonId') as string | undefined;
  const xp = season ? (await db.doc(`users/${uid}/seasons/${season}`).get()).get('xp') : 0;
  const xpNumber = typeof xp === 'number' ? xp : 0;
  const rank = xpNumber >= 10000 ? 'Legend' : xpNumber >= 5000 ? 'Diamond' : xpNumber >= 3000 ? 'Platinum' :
    xpNumber >= 1500 ? 'Gold' : xpNumber >= 500 ? 'Silver' : 'Bronze';
  const photo = user.get('photoUrl');
  return {playerId:user.get('playerId'), username:cleanName(user.get('displayName')),
    avatarUrl:typeof photo === 'string' && /^https:\/\//.test(photo) ? photo : '', rank};
}

async function makePlayerId(uid: string) {
  const profile = db.doc(`publicPlayers/${uid}`);
  const existing = await profile.get();
  if (existing.exists && existing.get('playerId')) return existing.get('playerId') as string;
  for (let attempt = 0; attempt < 8; attempt++) {
    const candidate = randomBytes(5).toString('hex').toUpperCase();
    try {
      await db.runTransaction(async tx => {
        const [current, collision, user] = await tx.getAll(profile, ids.doc(candidate), db.doc(`users/${uid}`));
        if (current.exists && current.get('playerId')) return;
        if (collision.exists) throw new HttpsError('aborted', 'Player ID collision; retry');
        if (!user.exists) throw new HttpsError('failed-precondition', 'Profile is not initialized');
        const seasonDate = new Date(Date.now() + 5.5 * 60 * 60 * 1000);
        const quarter = Math.floor(seasonDate.getUTCMonth() / 3) + 1;
        const seasonId = `${seasonDate.getUTCFullYear()}-Q${quarter}`;
        tx.create(ids.doc(candidate), {uid, createdAt:FieldValue.serverTimestamp()});
        tx.set(profile, {playerId:candidate, displayName:cleanName(user.get('displayName')),
          photoUrl:typeof user.get('photoUrl') === 'string' ? user.get('photoUrl') : '', seasonId,
          createdAt:FieldValue.serverTimestamp()}, {merge:true});
      });
      const saved = await profile.get();
      return saved.get('playerId') as string;
    } catch (error) {
      if (!(error instanceof HttpsError) || error.code !== 'aborted') throw error;
    }
  }
  throw new HttpsError('resource-exhausted', 'Could not allocate a public player ID');
}

export const getPublicPlayer = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const id = await makePlayerId(uid);
  const [user, publicDoc] = await Promise.all([db.doc(`users/${uid}`).get(), db.doc(`publicPlayers/${uid}`).get()]);
  const displayName=cleanName(user.get('displayName'));
  const photoUrl=typeof user.get('photoUrl')==='string'?user.get('photoUrl'):'';
  if(publicDoc.get('displayName')!==displayName||publicDoc.get('photoUrl')!==photoUrl)
    await db.doc(`publicPlayers/${uid}`).update({displayName,photoUrl,updatedAt:FieldValue.serverTimestamp()});
  return {playerId:id, card:await userCard(uid)};
});

export const findPublicPlayer = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const id = playerId(req.data?.playerId);
  const target = (await ids.doc(id).get()).get('uid');
  if (typeof target !== 'string') throw new HttpsError('not-found', 'Player ID not found');
  if (target === uid) throw new HttpsError('failed-precondition', 'That is your player ID');
  const [blockedBy,blockedTarget,card,friends] = await Promise.all([db.doc(`blocks/${uid}/players/${target}`).get(),
    db.doc(`blocks/${target}/players/${uid}`).get(),userCard(target),friendRef(uid, target).get()]);
  if (blockedBy.exists||blockedTarget.exists) throw new HttpsError('not-found', 'Player ID not found');
  return {card, isFriend:friends.exists};
});

export const listFriends = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const size = Math.max(1, Math.min(Number(req.data?.limit) || 20, 30));
  let query=db.collection(`friendships/${uid}/friends`).orderBy('createdAt', 'desc').orderBy(FieldPath.documentId(),'desc');
  if(typeof req.data?.beforeMillis==='number'&&typeof req.data?.beforeId==='string')
    query=query.startAfter(Timestamp.fromMillis(req.data.beforeMillis),req.data.beforeId);
  const rows = await query.limit(size + 1).get();
  const visible = rows.docs.slice(0, size);
  const cards = await Promise.all(visible.map(row => userCard(row.id)));
  return {friends:cards.filter(Boolean), hasMore:rows.size > size,
    nextCursor:visible.length?{createdAt:visible.at(-1)?.get('createdAt')?.toMillis()??null,id:visible.at(-1)?.id}:null};
});

export const listFriendRequests = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const rows = await db.collection(`friendInbox/${uid}/items`).where('status', '==', 'pending')
    .orderBy('createdAt', 'desc').limit(30).get();
  const now = Date.now();
  const items = await Promise.all(rows.docs.filter(row => (row.get('expiresAt') as Timestamp).toMillis() > now)
    .map(async row => {
      const request=await db.doc(`friendRequests/${row.id}`).get();
      return {id:row.id,card:request.exists?await userCard(request.get('fromUid')):null,
        createdAt:row.get('createdAt')?.toMillis()};
    }));
  const outgoingRows=await db.collection('friendRequests').where('fromUid','==',uid).where('status','==','pending')
    .orderBy('createdAt','desc').limit(30).get();
  const outgoing=await Promise.all(outgoingRows.docs.filter(row=>(row.get('expiresAt') as Timestamp).toMillis()>now)
    .map(async row=>({id:row.id,card:await userCard(row.get('toUid')),createdAt:row.get('createdAt')?.toMillis()})));
  return {incoming:items,outgoing};
});

export const sendFriendRequest = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const targetId = playerId(req.data?.playerId);
  const target = (await ids.doc(targetId).get()).get('uid');
  if (typeof target !== 'string' || target === uid) throw new HttpsError('not-found', 'Player ID not found');
  const id = requestKey(uid, target);
  const reverseId = requestKey(target, uid);
  const request = db.doc(`friendRequests/${id}`);
  await db.runTransaction(async tx => {
    const [a, b, current, reverse, friendship] = await tx.getAll(blockRef(uid, target), blockRef(target, uid), request,
      db.doc(`friendRequests/${reverseId}`), friendRef(uid, target));
    if (a.exists || b.exists) throw new HttpsError('permission-denied', 'This player is unavailable');
    if (friendship.exists) throw new HttpsError('already-exists', 'You are already friends');
    if (reverse.exists && reverse.get('status') === 'pending' && reverse.get('expiresAt').toMillis() > Date.now())
      throw new HttpsError('already-exists', 'This player already sent you a friend request');
    if (current.exists && current.get('status') === 'pending' && current.get('expiresAt').toMillis() > Date.now())
      return;
    const expiresAt = Timestamp.fromMillis(Date.now() + 7 * 86_400_000);
    tx.set(request, {fromUid:uid, toUid:target, status:'pending', createdAt:FieldValue.serverTimestamp(), expiresAt});
    tx.set(inboxRef(target, id), {status:'pending', createdAt:FieldValue.serverTimestamp(), expiresAt});
    tx.set(noticeRef(target), {type:'friend_request', read:false, createdAt:FieldValue.serverTimestamp(),expiresAt});
  });
  const sender=(await db.doc(`publicPlayers/${uid}`).get()).get('displayName');
  await sendOptionalPush(target,'Friend request',`${cleanName(sender)} sent you a friend request.`,{type:'friend_request'});
  return {requestId:id};
});

export const respondFriendRequest = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const id = inviteId(req.data?.requestId);
  const accept = req.data?.accept === true;
  const request = db.doc(`friendRequests/${id}`);
  await db.runTransaction(async tx => {
    const snap = await tx.get(request);
    if (!snap.exists || snap.get('toUid') !== uid) throw new HttpsError('not-found', 'Friend request not found');
    if (snap.get('status') === 'accepted') return;
    if (snap.get('status') !== 'pending' || snap.get('expiresAt').toMillis() <= Date.now())
      throw new HttpsError('failed-precondition', 'Friend request expired');
    const from = snap.get('fromUid') as string;
    if (accept && await blocked(tx, uid, from)) throw new HttpsError('permission-denied', 'This player is blocked');
    const next = accept ? 'accepted' : 'rejected';
    tx.update(request, {status:next, respondedAt:FieldValue.serverTimestamp()});
    tx.update(inboxRef(uid, id), {status:next});
    if (accept) {
      tx.set(friendRef(uid, from), {createdAt:FieldValue.serverTimestamp()});
      tx.set(friendRef(from, uid), {createdAt:FieldValue.serverTimestamp()});
      tx.set(noticeRef(from), {type:'friend_accepted', read:false, createdAt:FieldValue.serverTimestamp(),expiresAt:notificationExpiry()});
    }
  });
  if(accept) {
    const sender=(await db.doc(`publicPlayers/${uid}`).get()).get('displayName');
    await sendOptionalPush((await request.get()).get('fromUid'),'Friend accepted',`${cleanName(sender)} accepted your friend request.`,{type:'friend_accepted'});
  }
  return {status:accept ? 'accepted' : 'rejected'};
});

export const cancelFriendRequest = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const id = inviteId(req.data?.requestId);
  const ref = db.doc(`friendRequests/${id}`);
  await db.runTransaction(async tx => {
    const snap = await tx.get(ref);
    if (!snap.exists || snap.get('fromUid') !== uid) throw new HttpsError('not-found', 'Friend request not found');
    if (snap.get('status') === 'pending') {
      tx.update(ref, {status:'cancelled'});
      tx.delete(inboxRef(snap.get('toUid'), id));
    }
  });
  return {status:'cancelled'};
});

export const removeFriend = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const target = (await ids.doc(playerId(req.data?.playerId)).get()).get('uid');
  if (typeof target !== 'string' || target === uid) throw new HttpsError('not-found', 'Friend not found');
  await db.runTransaction(async tx => {
    const [a,b] = await tx.getAll(friendRef(uid,target), friendRef(target,uid));
    if (!a.exists) throw new HttpsError('not-found', 'Friend not found');
    tx.delete(a.ref); if (b.exists) tx.delete(b.ref);
  });
  return {removed:true};
});

export const blockPlayer = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const target = (await ids.doc(playerId(req.data?.playerId)).get()).get('uid');
  if (typeof target !== 'string' || target === uid) throw new HttpsError('not-found', 'Player not found');
  await db.runTransaction(async tx => {
    const [own, theirs] = await tx.getAll(friendRef(uid,target), friendRef(target,uid));
    tx.set(blockRef(uid,target), {createdAt:FieldValue.serverTimestamp()});
    if (own.exists) tx.delete(own.ref); if (theirs.exists) tx.delete(theirs.ref);
  });
  return {blocked:true};
});

function initial(game: Game, players: [string,string]) {
  const {shots, hits, ...state} = replay(game, players, []);
  return state;
}
function matchData(game: Game, players: [string,string], names: [string,string], mode: 'private'|'challenge'|'rematch') {
  const setup = game === 'mini_battleship';
  return {protocolVersion:1, mode, game, playerIds:players, names:{[players[0]]:names[0], [players[1]]:names[1]},
    status:'active', version:0, moves:[], ready:setup ? [false,false] : [true,true],
    gameState:setup ? null : initial(game, players), deadlineMs:Date.now() + (setup ? 60_000 : 30_000)};
}

export const createPrivateRoom = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const game = gameId(req.data?.game);
  const host = db.doc(`users/${uid}`);
  for (let i = 0; i < 8; i++) {
    const code = roomCode(); const room = db.doc(`privateRooms/${code}`);
    try {
      await db.runTransaction(async tx => {
        const [exists, profile] = await tx.getAll(room, host);
        if (exists.exists) throw new HttpsError('already-exists', 'Room code collision');
        if (!profile.exists) throw new HttpsError('failed-precondition', 'Profile is not initialized');
        tx.create(room, {code, mode:'private', game,
          hostName:cleanName(profile.get('displayName')),guestName:null,status:'waiting',
          ready:{host:false,guest:false}, createdAt:FieldValue.serverTimestamp(), expiresAt:Timestamp.fromMillis(Date.now()+300_000)});
        tx.create(db.doc(`privateRoomAccess/${code}`),{hostUid:uid,guestUid:null});
      });
      return {code};
    } catch (error) {
      if (!(error instanceof HttpsError) || error.code !== 'already-exists') throw error;
    }
  }
  throw new HttpsError('resource-exhausted', 'Could not allocate a room code');
});

export const joinPrivateRoom = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const code = typeof req.data?.code === 'string' ? req.data.code.trim().toUpperCase() : '';
  if (!/^[A-HJ-NP-Z2-9]{6}$/.test(code)) throw new HttpsError('invalid-argument', 'Enter a six-character room code');
  const room = db.doc(`privateRooms/${code}`);
  await db.runTransaction(async tx => {
    const accessRef=db.doc(`privateRoomAccess/${code}`);
    const [snap,access,profile] = await tx.getAll(room, accessRef, db.doc(`users/${uid}`));
    if (!snap.exists || !access.exists || snap.get('status') !== 'waiting') throw new HttpsError('not-found', 'Room is unavailable');
    if (snap.get('expiresAt').toMillis() <= Date.now()) throw new HttpsError('deadline-exceeded', 'Room expired');
    const hostUid=access.get('hostUid') as string;
    if (hostUid === uid) throw new HttpsError('failed-precondition', 'You cannot join your own room');
    if (!profile.exists) throw new HttpsError('failed-precondition', 'Profile is not initialized');
    const guest = access.get('guestUid');
    if (guest && guest !== uid) throw new HttpsError('already-exists', 'Room already has two players');
    if (!guest) tx.update(room, {guestName:cleanName(profile.get('displayName')),
      ready:{host:false,guest:false},expiresAt:Timestamp.fromMillis(Date.now()+300_000)});
    if(!guest)tx.update(accessRef,{guestUid:uid});
  });
  return {code};
});

export const setPrivateRoomReady = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const code = typeof req.data?.code === 'string' ? req.data.code.trim().toUpperCase() : '';
  if (!/^[A-HJ-NP-Z2-9]{6}$/.test(code)) throw new HttpsError('invalid-argument', 'Invalid room code');
  const readyValue = req.data?.ready !== false;
  const room = db.doc(`privateRooms/${code}`);
  const accessRef=db.doc(`privateRoomAccess/${code}`);
  const newMatch = matches.doc();
  return db.runTransaction(async tx => {
    const [snap,access] = await tx.getAll(room,accessRef);
    const hostUid=access.get('hostUid') as string|undefined; const guestUid=access.get('guestUid') as string|undefined;
    if (!snap.exists || !access.exists || !hostUid || !guestUid || ![hostUid,guestUid].includes(uid)) throw new HttpsError('permission-denied','Room unavailable');
    if (snap.get('status') !== 'waiting' || snap.get('expiresAt').toMillis() <= Date.now()) throw new HttpsError('deadline-exceeded','Room expired');
    const role=uid===hostUid?'host':'guest'; const ready = {...(snap.get('ready') ?? {}), [role]:readyValue};
    if (ready.host && ready.guest) {
      const players: [string,string] = [hostUid,guestUid];
      const profiles = await tx.getAll(...players.map(player => db.doc(`users/${player}`)));
      tx.create(newMatch, matchData(snap.get('game'), players, profiles.map(p => cleanName(p.get('displayName'))) as [string,string], 'private'));
      tx.update(room, {ready, status:'active', matchId:newMatch.id, expiresAt:FieldValue.delete()});
      return {status:'active', matchId:newMatch.id};
    }
    tx.update(room, {ready});
    return {status:'waiting'};
  });
});

export const createFriendChallenge = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const target = (await ids.doc(playerId(req.data?.playerId)).get()).get('uid');
  if (typeof target !== 'string' || target === uid) throw new HttpsError('not-found','Friend not found');
  const game = gameId(req.data?.game); const challenge = db.collection('challenges').doc();
  const expiresAt = Timestamp.fromMillis(Date.now()+10*60_000);
  const fromName=cleanName((await db.doc(`publicPlayers/${uid}`).get()).get('displayName'));
  const targetLimit=db.doc(`socialLimits/${uid}/recipients/${target}`);
  await db.runTransaction(async tx => {
    const [friend, a, b, limit] = await tx.getAll(friendRef(uid,target),blockRef(uid,target),blockRef(target,uid),targetLimit);
    if (!friend.exists) throw new HttpsError('permission-denied','Challenges are limited to friends');
    if (a.exists || b.exists) throw new HttpsError('permission-denied','This player is unavailable');
    const prior=limit.exists?limit.get('windowStartedAt') as Timestamp:undefined;
    const active=prior&&Date.now()-prior.toMillis()<10*60_000;
    const savedCount=limit.get('count');
    const count=active&&typeof savedCount==='number'?savedCount:0;
    if(count>=3) throw new HttpsError('resource-exhausted','You have sent too many challenges to this friend. Try again later.');
    tx.set(targetLimit,{windowStartedAt:active?prior:Timestamp.now(),count:count+1,
      expiresAt:Timestamp.fromMillis(Date.now()+15*60_000)});
    tx.create(challenge,{fromUid:uid,toUid:target,game,mode:'challenge',status:'pending',createdAt:FieldValue.serverTimestamp(),expiresAt});
    tx.set(challengeInboxRef(target,challenge.id),{fromName,game,status:'pending',createdAt:FieldValue.serverTimestamp(),expiresAt});
    tx.set(noticeRef(target),{type:'battle_invitation',challengeId:challenge.id,read:false,createdAt:FieldValue.serverTimestamp(),expiresAt});
  });
  await sendOptionalPush(target,'Battle invitation',`A friend challenged you to ${game}.`,{type:'battle_invitation',challengeId:challenge.id});
  return {challengeId:challenge.id,expiresAt:expiresAt.toMillis()};
});

export const respondFriendChallenge = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social');
  const id = inviteId(req.data?.challengeId); const accept = req.data?.accept === true;
  const challenge = db.doc(`challenges/${id}`); const match = matches.doc();
  const result = await db.runTransaction(async tx => {
    const snap = await tx.get(challenge);
    if (!snap.exists || snap.get('toUid') !== uid) throw new HttpsError('not-found','Challenge not found');
    if(snap.get('status')==='accepted') return {status:'accepted',matchId:snap.get('matchId')};
    if(snap.get('status')==='declined') return {status:'declined'};
    if (snap.get('status') !== 'pending' || snap.get('expiresAt').toMillis() <= Date.now()) throw new HttpsError('deadline-exceeded','Challenge expired');
    const from = snap.get('fromUid') as string;
    if (!accept) {
      tx.update(challenge,{status:'declined',respondedAt:FieldValue.serverTimestamp()});
      tx.update(challengeInboxRef(uid,id),{status:'declined'});
      tx.set(noticeRef(from),{type:'challenge_declined',read:false,createdAt:FieldValue.serverTimestamp(),expiresAt:notificationExpiry()});
      return {status:'declined'};
    }
    if (await blocked(tx,uid,from)) throw new HttpsError('permission-denied','This player is unavailable');
    const players: [string,string] = [from,uid];
    const profiles = await tx.getAll(...players.map(player => db.doc(`users/${player}`)));
    tx.create(match,matchData(snap.get('game'),players,profiles.map(p=>cleanName(p.get('displayName'))) as [string,string],'challenge'));
    tx.update(challenge,{status:'accepted',matchId:match.id,respondedAt:FieldValue.serverTimestamp()});
    tx.update(challengeInboxRef(uid,id),{status:'accepted',matchId:match.id});
    tx.set(noticeRef(from),{type:'challenge_accepted',matchId:match.id,read:false,createdAt:FieldValue.serverTimestamp(),expiresAt:notificationExpiry()});
    return {status:'accepted',matchId:match.id};
  });
  if(result.status==='accepted') await sendOptionalPush((await challenge.get()).get('fromUid'),'Challenge accepted','Your friend is ready to battle.',{type:'challenge_accepted',matchId:result.matchId});
  return result;
});

export const cancelFriendChallenge = onCall(social, async req => {
  const uid = await guardedCaller(req, 'social'); const id=inviteId(req.data?.challengeId);
  const ref=db.doc(`challenges/${id}`);
  await db.runTransaction(async tx=>{
    const snap=await tx.get(ref);
    if(!snap.exists||snap.get('fromUid')!==uid) throw new HttpsError('not-found','Challenge not found');
    if(snap.get('status')==='pending'){
      tx.update(ref,{status:'cancelled'}); tx.delete(challengeInboxRef(snap.get('toUid'),id));
    }
  });
  return {status:'cancelled'};
});

export const listSentChallenges = onCall(social, async req => {
  const uid=await guardedCaller(req,'social');
  const rows=await db.collection('challenges').where('fromUid','==',uid).where('status','==','pending')
    .orderBy('createdAt','desc').limit(30).get();
  const now=Date.now();
  return {items:rows.docs.filter(doc=>(doc.get('expiresAt') as Timestamp).toMillis()>now).map(doc=>({
    id:doc.id,game:doc.get('game'),expiresAt:(doc.get('expiresAt') as Timestamp).toMillis(),
  }))};
});

export const requestRematch = onCall(social, async req => {
  const uid = await guardedCaller(req,'social'); const id=inviteId(req.data?.matchId);
  const source=matches.doc(id); const request=db.doc(`rematchRequests/${id}`);
  const result=await db.runTransaction(async tx=>{
    const [match,saved]=await tx.getAll(source,request);
    const players=match.get('playerIds') as string[]|undefined;
    if(!players?.includes(uid)) throw new HttpsError('permission-denied','Match unavailable');
    if(!['won','draw'].includes(match.get('status'))) throw new HttpsError('failed-precondition','Finish the match first');
    if(saved.exists && saved.get('status')==='pending') return {status:'pending',alreadyPending:true};
    if(saved.exists && saved.get('status')==='accepted') return {status:'accepted',matchId:saved.get('newMatchId'),alreadyAccepted:true};
    const expiresAt=Timestamp.fromMillis(Date.now()+10*60_000);
    tx.set(request,{playerIds:players,game:match.get('game'),requesterUid:uid,acceptedBy:[uid],status:'pending',createdAt:FieldValue.serverTimestamp(),expiresAt});
    const other=players.find(player=>player!==uid)!;
    tx.set(noticeRef(other),{type:'rematch_invitation',sourceMatchId:id,read:false,createdAt:FieldValue.serverTimestamp(),expiresAt});
    return {status:'pending'};
  });
  if(result.status==='pending'&&!result.alreadyPending) {
    const sourceMatch=await source.get();
    const other=(sourceMatch.get('playerIds') as string[]).find(player=>player!==uid)!;
    await sendOptionalPush(other,'Rematch invitation','Your rival wants another battle.',{type:'rematch_invitation',matchId:id});
  }
  return result;
});

export const respondRematch = onCall(social, async req => {
  const uid=await guardedCaller(req,'social'); const id=inviteId(req.data?.matchId); const accept=req.data?.accept===true;
  const request=db.doc(`rematchRequests/${id}`); const match=matches.doc();
  const result=await db.runTransaction(async tx=>{
    const saved=await tx.get(request); const players=saved.get('playerIds') as [string,string]|undefined;
    if(!saved.exists||!players?.includes(uid)) throw new HttpsError('permission-denied','Rematch unavailable');
    if(saved.get('status')==='accepted') return {status:'accepted',matchId:saved.get('newMatchId'),alreadyAccepted:true};
    if(saved.get('status')!=='pending'||saved.get('expiresAt').toMillis()<=Date.now()) throw new HttpsError('deadline-exceeded','Rematch expired');
    const requester=saved.get('requesterUid') as string;
    if(uid===requester) throw new HttpsError('failed-precondition','Wait for the other player');
    if(!accept){tx.update(request,{status:'declined'});return {status:'declined'};}
    const ordered=saved.get('acceptedBy') as string[];
    if(ordered.includes(uid)) return {status:'pending'};
    const [blockedA,blockedB]=await tx.getAll(blockRef(uid,requester),blockRef(requester,uid));
    if(blockedA.exists||blockedB.exists) throw new HttpsError('permission-denied','This player is unavailable');
    const profiles=await tx.getAll(...players.map(player=>db.doc(`users/${player}`)));
    tx.create(match,matchData(saved.get('game'),players,profiles.map(p=>cleanName(p.get('displayName'))) as [string,string],'rematch'));
    tx.update(request,{status:'accepted',acceptedBy:[requester,uid],newMatchId:match.id,expiresAt:FieldValue.delete()});
    tx.set(noticeRef(requester),{type:'rematch_accepted',sourceMatchId:id,matchId:match.id,read:false,
      createdAt:FieldValue.serverTimestamp(),expiresAt:notificationExpiry()});
    return {status:'accepted',matchId:match.id,alreadyAccepted:false};
  });
  if(result.status==='accepted'&&!result.alreadyAccepted) {
    const saved=await request.get();
    await sendOptionalPush(saved.get('requesterUid'),'Rematch accepted','Your next Turnix battle is ready.',
      {type:'rematch_accepted',matchId:result.matchId});
  }
  return result;
});

export const registerNotificationToken = onCall(social, async req => {
  const uid=await guardedCaller(req,'social'); const token=req.data?.token;
  if(typeof token!=='string'||token.length<40||token.length>4096) throw new HttpsError('invalid-argument','Invalid notification token');
  await db.doc(`notificationTokens/${uid}`).set({token,updatedAt:FieldValue.serverTimestamp()},{merge:true});
  return {registered:true};
});

export const setNotificationPreferences = onCall(social, async req => {
  const uid=await guardedCaller(req,'social'); const enabled=req.data?.pushEnabled===true;
  await db.doc(`notificationPreferences/${uid}`).set({pushEnabled:enabled,updatedAt:FieldValue.serverTimestamp()},{merge:true});
  return {pushEnabled:enabled};
});

export const listNotifications = onCall(social, async req => {
  const uid=await guardedCaller(req,'social'); const size=Math.max(1,Math.min(Number(req.data?.limit)||20,30));
  let query=db.collection(`notifications/${uid}/items`).orderBy('createdAt','desc').orderBy(FieldPath.documentId(),'desc');
  if(typeof req.data?.beforeMillis==='number'&&typeof req.data?.beforeId==='string')
    query=query.startAfter(Timestamp.fromMillis(req.data.beforeMillis),req.data.beforeId);
  const rows=await query.limit(size+1).get();
  const items=rows.docs.slice(0,size).map(doc=>({id:doc.id,type:doc.get('type'),read:doc.get('read')===true,
    createdAt:doc.get('createdAt')?.toMillis()??0,matchId:doc.get('matchId')??null,
    challengeId:doc.get('challengeId')??null,sourceMatchId:doc.get('sourceMatchId')??null,
    card:null}));
  const pending=await db.collection(`notifications/${uid}/items`).where('read','==',false).count().get();
  return {items,unreadCount:pending.data().count,hasMore:rows.size>size,
    nextCursor:items.length?{createdAt:items.at(-1)?.createdAt??null,id:rows.docs.at(size-1)?.id}:null};
});

export const markNotificationsRead = onCall(social, async req => {
  const uid=await guardedCaller(req,'social'); const raw=req.data?.ids;
  if(!Array.isArray(raw)||raw.length>30||raw.some(id=>typeof id!=='string'||id.length>128)) throw new HttpsError('invalid-argument','Invalid notification IDs');
  const batch=db.batch(); for(const id of raw) batch.update(db.doc(`notifications/${uid}/items/${id}`),{read:true});
  await batch.commit(); return {updated:raw.length};
});

export const publishAnnouncement = onCall(social, async req => {
  const uid=await guardedCaller(req,'social');
  const account=await getAuth().getUser(uid);
  if(account.disabled||account.customClaims?.referralAdmin!==true) throw new HttpsError('permission-denied','Administrator required');
  const title=typeof req.data?.title==='string'?req.data.title.trim().slice(0,80):'';
  const body=typeof req.data?.body==='string'?req.data.body.trim().slice(0,500):'';
  if(!title||!body) throw new HttpsError('invalid-argument','Announcement text is required');
  const ref=db.collection('announcements').doc(); await ref.set({title,body,createdAt:FieldValue.serverTimestamp(),published:true});
  return {id:ref.id};
});

export async function sendOptionalPush(uid: string, title: string, body: string, data: Record<string,string> = {}) {
  try {
    const [preference, token] = await Promise.all([db.doc(`notificationPreferences/${uid}`).get(),db.doc(`notificationTokens/${uid}`).get()]);
    const value=token.get('token');
    if(preference.get('pushEnabled')!==true||typeof value!=='string') return;
    await getMessaging().send({token:value,notification:{title,body},data});
  } catch (error) { console.warn('Optional Turnix push failed', error instanceof Error ? error.name : 'unknown'); }
}
