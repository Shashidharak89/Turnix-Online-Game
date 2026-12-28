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
      await setDoc(doc(db,'onlineMatches',match), {playerIds:[user,'other'], status:'active'});
    });
    const db = env.authenticatedContext(user,{firebase:{sign_in_provider:'google.com'}}).firestore();
    await assertSucceeds(getDoc(doc(db,'onlineMatches',match)));
    await assertFails(updateDoc(doc(db,'onlineMatches',match), {status:'won', reward:{winnerUid:user, amount:10}}));
    await assertFails(updateDoc(doc(db,'users',user), {coins:increment(10)}));
    await assertFails(updateDoc(doc(db,'users',user), {verifiedOnlineWins:increment(1)}));
    await assertFails(setDoc(doc(db,'users',user,'coinTransactions',`online-${match}`),
      {type:'online_win', amount:10, matchId:match, createdAt:serverTimestamp()}));
  } finally {
    await env.cleanup();
  }
});
