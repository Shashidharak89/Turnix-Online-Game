import test from 'node:test';
import {readFileSync} from 'node:fs';
import {initializeTestEnvironment, assertFails, assertSucceeds} from '@firebase/rules-unit-testing';
import {doc, getDoc, setDoc, updateDoc, increment, serverTimestamp} from 'firebase/firestore';

test('only the server can award coins or modify an authoritative result', async () => {
  const env = await initializeTestEnvironment({projectId:'demo-turnix', firestore:{
    rules:readFileSync(new URL('../firebase/firestore.rules', import.meta.url), 'utf8'),
  }});
  try {
    const user = 'rules-reward-player';
    const match = 'rules-reward-match';
    await env.withSecurityRulesDisabled(async context => {
      const db = context.firestore();
      await setDoc(doc(db,'users',user), {coins:10});
      await setDoc(doc(db,'leaderboards','all','players',user), {uid:user,wins:1});
      await setDoc(doc(db,'onlineMatches',match), {playerIds:[user,'other'], status:'active'});
    });
    const db = env.authenticatedContext(user,{firebase:{sign_in_provider:'google.com'}}).firestore();
    await assertSucceeds(getDoc(doc(db,'onlineMatches',match)));
    for (const path of ['referrals', 'referralCodes', 'referralAccounts', 'referralStats', 'referralReview', 'referralConfig']) {
      const ref = doc(db, path, user);
      await assertFails(getDoc(ref));
      await assertFails(setDoc(ref, {status:'approved', amount:50, uid:user}));
    }
    for (const path of ['seasons/2026-Q1','missionClaims/d-1-0','missionProgress/d-1','progression/archive','medals/2026-Q1']) {
      await assertFails(setDoc(doc(db,`users/${user}/${path}`), {xp:10000, medal:'Legend'}));
    }
    const ranked = doc(db,'leaderboards','all','players',user);
    await assertSucceeds(getDoc(ranked));
    await assertFails(updateDoc(ranked,{wins:increment(1)}));
    await assertFails(setDoc(doc(db,'leaderboards','week-test','players',user),{uid:user,wins:1}));
    await assertFails(updateDoc(doc(db,'onlineMatches',match), {status:'won', reward:{winnerUid:user, amount:10}}));
    await assertFails(updateDoc(doc(db,'users',user), {coins:increment(10)}));
    await assertFails(updateDoc(doc(db,'users',user), {loginStreak:99, lastEligibleLoginDay:99999}));
    await assertFails(updateDoc(doc(db,'users',user), {lastCheckinDay:99999, currentStreak:99, coins:increment(10)}));
    await assertFails(setDoc(doc(db,'users',user,'coinTransactions','checkin-99999'),
      {type:'daily_checkin', amount:10, createdAt:serverTimestamp()}));
    await assertFails(updateDoc(doc(db,'users',user), {verifiedOnlineWins:increment(1)}));
    await assertFails(setDoc(doc(db,'users',user,'coinTransactions',`online-${match}`),
      {type:'online_win', amount:10, matchId:match, createdAt:serverTimestamp()}));
  } finally {
    await env.cleanup();
  }
});
