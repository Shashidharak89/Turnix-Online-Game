import {after, before, test} from 'node:test';
import {readFileSync} from 'node:fs';
import {initializeTestEnvironment, assertFails, assertSucceeds} from '@firebase/rules-unit-testing';
import {doc, getDoc, setDoc, updateDoc, serverTimestamp} from 'firebase/firestore';
import {get, ref, set} from 'firebase/database';

const projectId = 'demo-turnix';
let env;
const google = uid => env.authenticatedContext(uid, {
  name:uid,email:`${uid}@example.test`,firebase:{sign_in_provider:'google.com'},
});
before(async () => {
  env = await initializeTestEnvironment({projectId,
    firestore:{rules:readFileSync(new URL('../firebase/firestore.rules', import.meta.url),'utf8')},
    database:{rules:readFileSync(new URL('../firebase/database.rules.json', import.meta.url),'utf8')},
  });
});
after(async () => { await env?.cleanup(); });

test('current registration preserves Google identity and server-owned fields', async () => {
  const profile = {uid:'rules-new',displayName:'rules-new',email:'rules-new@example.test',photoUrl:'',
    role:'user',coins:0,createdAt:serverTimestamp()};
  const owner = google('rules-new').firestore();
  const profileRef = doc(owner,'users','rules-new');
  await assertFails(setDoc(profileRef,{...profile,coins:1}));
  await assertSucceeds(setDoc(profileRef,profile));
  await assertFails(updateDoc(profileRef,{role:'admin'}));
  await assertFails(getDoc(doc(google('outsider').firestore(),'users','rules-new')));
});

test('legacy direct matchmaking is closed while participants can read history', async () => {
  await env.withSecurityRulesDisabled(async context => {
    await setDoc(doc(context.firestore(),'matches','legacy'),{playerIds:['a','b'],status:'won'});
  });
  const own = google('a').firestore();
  await assertFails(setDoc(doc(own,'matchmaking','ticTacToe'),{uid:'a'}));
  await assertFails(setDoc(doc(own,'sessions','a'),{state:'waiting'}));
  await assertFails(setDoc(doc(own,'onlineSessions','a'),{state:'matched',matchId:'legacy'}));
  await assertFails(setDoc(doc(own,'matches','fabricated'),{playerIds:['a','b']}));
  await assertSucceeds(getDoc(doc(own,'matches','legacy')));
  await assertFails(getDoc(doc(google('c').firestore(),'matches','legacy')));
});

test('authoritative match and both Firebase paths expose fleets only to their owner', async () => {
  await env.withSecurityRulesDisabled(async context => {
    const db = context.firestore();
    await setDoc(doc(db,'onlineMatches','fleet-test'),{playerIds:['a','b'],status:'active'});
    await setDoc(doc(db,'onlineFleets','fleet-test','players','a'),{cells:[0,1,4,5]});
    await set(ref(context.database(),'authoritativeMatches/fleet-test'),{members:{a:true,b:true},version:1});
  });
  const a = google('a');
  const b = google('b');
  const c = google('c');
  await assertSucceeds(getDoc(doc(a.firestore(),'onlineFleets','fleet-test','players','a')));
  await assertFails(getDoc(doc(b.firestore(),'onlineFleets','fleet-test','players','a')));
  await assertFails(getDoc(doc(c.firestore(),'onlineMatches','fleet-test')));
  await assertFails(setDoc(doc(a.firestore(),'onlineMatches','fleet-test'),{winnerUid:'a'}));
  await assertSucceeds(get(ref(a.database(),'authoritativeMatches/fleet-test')));
  await assertFails(get(ref(c.database(),'authoritativeMatches/fleet-test')));
  await assertFails(set(ref(b.database(),'authoritativeMatches/fleet-test/version'),2));
});

test('social records are server-written, private to participants and scoped to each inbox', async () => {
  await env.withSecurityRulesDisabled(async context => {
    const db = context.firestore();
    await setDoc(doc(db,'privateRooms','ROOM42'),{hostName:'A',guestName:'B',ready:{host:false,guest:false},status:'waiting'});
    await setDoc(doc(db,'privateRooms','ROOM43'),{hostName:'A',guestName:null,ready:{host:false,guest:false},status:'waiting'});
    await setDoc(doc(db,'privateRoomAccess','ROOM42'),{hostUid:'social-a',guestUid:'social-b'});
    await setDoc(doc(db,'privateRoomAccess','ROOM43'),{hostUid:'social-a',guestUid:null});
    await setDoc(doc(db,'notifications','social-a','items','notice-a'),{read:false,type:'friend_request'});
    await setDoc(doc(db,'challengeInbox','social-a','items','challenge-a'),{status:'pending'});
    await setDoc(doc(db,'challenges','challenge-root'),{fromUid:'social-a',toUid:'social-b',status:'pending'});
  });
  const a=google('social-a').firestore(), b=google('social-b').firestore(), c=google('social-c').firestore();
  await assertSucceeds(getDoc(doc(a,'privateRooms','ROOM42')));
  await assertSucceeds(getDoc(doc(b,'privateRooms','ROOM42')));
  await assertFails(getDoc(doc(c,'privateRooms','ROOM42')));
  await assertSucceeds(getDoc(doc(a,'notifications','social-a','items','notice-a')));
  await assertFails(getDoc(doc(b,'notifications','social-a','items','notice-a')));
  await assertSucceeds(getDoc(doc(a,'challengeInbox','social-a','items','challenge-a')));
  await assertFails(getDoc(doc(a,'challenges','challenge-root')));
  await assertFails(getDoc(doc(b,'challenges','challenge-root')));
  await assertFails(setDoc(doc(a,'friendRequests','forged'),{fromUid:'social-a',toUid:'social-c',status:'accepted'}));
  await assertFails(updateDoc(doc(a,'privateRooms','ROOM42'),{guestUid:'social-c',status:'active'}));
});
