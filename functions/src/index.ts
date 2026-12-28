import {initializeApp} from 'firebase-admin/app';
import {FieldValue, getFirestore} from 'firebase-admin/firestore';
import {onCall, HttpsError} from 'firebase-functions/v2/https';
import {setGlobalOptions} from 'firebase-functions/v2';
import {logger} from 'firebase-functions';
import {getDatabase} from 'firebase-admin/database';
import {games, replay, submitMove, type Game, type Move, type Fleets} from './games.js';
initializeApp();
setGlobalOptions({region:'us-central1', maxInstances:5, memory:'256MiB', timeoutSeconds:30});
const db=getFirestore();
const rtdb=getDatabase();
const requireUser=(uid:string|undefined, app?:unknown)=>{if(!uid) throw new HttpsError('unauthenticated','Sign in required'); if(!app) throw new HttpsError('failed-precondition','App Check required'); return uid;};
const rate=async(uid:string,key:string,limit=12)=>{const ref=db.doc(`rateLimits/${uid}_${key}`); await db.runTransaction(async tx=>{const s=await tx.get(ref);const now=Date.now();const d=s.data();if(d&&now-d.startedAt<60000&&d.count>=limit) throw new HttpsError('resource-exhausted','Try again later');tx.set(ref,{startedAt:d&&now-d.startedAt<60000?d.startedAt:now,count:d&&now-d.startedAt<60000?d.count+1:1});});};
export const getLeaderboard=onCall({enforceAppCheck:true},async req=>{const uid=requireUser(req.auth?.uid,req.app);const period=String(req.data?.period??'today');if(!['today','week','quarter','all'].includes(period))throw new HttpsError('invalid-argument','Invalid period');await rate(uid,'leaderboard',30);const snap=await db.collection('leaderboards').doc(period).collection('players').orderBy('wins','desc').orderBy('uid').limit(50).get();const rows=snap.docs.map(d=>({uid:d.id,wins:d.get('wins')??0,name:d.get('displayName')??'Turnix player',photoUrl:d.get('photoUrl')??null}));return {rows,hasMore:snap.size===50};});
export const attachReferral=onCall({enforceAppCheck:true},async req=>{const uid=requireUser(req.auth?.uid,req.app);const code=String(req.data?.code??'').trim().toUpperCase();if(!/^[A-Z0-9]{8}$/.test(code))throw new HttpsError('invalid-argument','Invalid referral code');await rate(uid,'referral',5);const codeSnap=await db.doc(`referralCodes/${code}`).get();if(!codeSnap.exists)throw new HttpsError('not-found','Referral code not found');const referrer=codeSnap.get('uid');if(referrer===uid)throw new HttpsError('failed-precondition','You cannot refer yourself');await db.runTransaction(async tx=>{const ref=db.doc(`referrals/${uid}`);const old=await tx.get(ref);if(old.exists)throw new HttpsError('already-exists','Referral attribution is already set');tx.create(ref,{referredUid:uid,referrerUid:referrer,status:'pending',qualifyingWins:0,createdAt:FieldValue.serverTimestamp()});});return {attached:true};});
export const onOnlineMatchFinalized=onCall({enforceAppCheck:true},async req=>{const uid=requireUser(req.auth?.uid,req.app);const matchId=String(req.data?.matchId??'');if(!/^[A-Za-z0-9_-]{8,128}$/.test(matchId))throw new HttpsError('invalid-argument','Invalid match id');await rate(uid,'finalize',8);logger.warn('Match finalization requires trusted move validation; reward withheld',{uid,matchId});throw new HttpsError('failed-precondition','Authoritative move history is not available to the reward validator; no reward was issued.');});

export const createOnlineMatch=onCall({enforceAppCheck:true},async req=>{
  const uid=requireUser(req.auth?.uid,req.app); const game=String(req.data?.game) as Game;
  if(!games.includes(game)) throw new HttpsError('invalid-argument','Unsupported game');
  await rate(uid,'createMatch',5);
  const id=db.collection('matches').doc().id;
  const profile=await db.doc(`users/${uid}`).get();
  if(!profile.exists) throw new HttpsError('failed-precondition','Profile not initialized');
  const state={game,playerIds:[uid],status:'waiting',moves:[],revision:0,createdAt:FieldValue.serverTimestamp()};
  await db.runTransaction(async tx=>tx.create(db.doc(`matches/${id}`),state));
  await rtdb.ref(`authoritativeMatches/${id}`).set({game,playerIds:[uid],status:'waiting',moves:[],revision:0});
  return {matchId:id,status:'waiting'};
});

export const submitOnlineMove=onCall({enforceAppCheck:true},async req=>{
  const uid=requireUser(req.auth?.uid,req.app); const id=String(req.data?.matchId??'');
  const action=req.data?.action; const sequence=req.data?.sequence;
  if(!/^[A-Za-z0-9_-]{8,128}$/.test(id)||!Number.isSafeInteger(action)||!Number.isSafeInteger(sequence)) throw new HttpsError('invalid-argument','Invalid move request');
  await rate(uid,'move',40);
  const ref=db.doc(`matches/${id}`);
  const outcome=await db.runTransaction(async tx=>{
    const snap=await tx.get(ref); if(!snap.exists) throw new HttpsError('not-found','Match not found');
    const data=snap.data()!; if(data.status!=='active'||!Array.isArray(data.playerIds)||data.playerIds.length!==2) throw new HttpsError('failed-precondition','Match is not active');
    const players=data.playerIds as [string,string]; const log=(data.moves??[]) as Move[];
    const privateData=snap.get('privateState'); const fleets=privateData?.fleets as Fleets|undefined;
    let result; try { result=submitMove(data.game as Game,players,log,uid,sequence,action,fleets); }
    catch(error) { throw new HttpsError('failed-precondition',error instanceof Error?error.message:'Move rejected'); }
    tx.update(ref,{moves:result.log,revision:result.state.sequence,gameState:result.state,status:result.state.ended?'completed':'active',winnerUid:result.state.winnerUid,updatedAt:FieldValue.serverTimestamp()});
    return result.state;
  });
  await rtdb.ref(`authoritativeMatches/${id}`).update({revision:outcome.sequence,gameState:outcome,status:outcome.ended?'completed':'active'});
  return outcome;
});
