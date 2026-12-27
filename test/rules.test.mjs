import { after, before, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { get as readDatabase, ref, set as writeDatabase } from "firebase/database";
import { initializeTestEnvironment, assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import {
  collection, doc, getDoc, getDocs, increment, onSnapshot, runTransaction, serverTimestamp, setDoc,
  Timestamp, updateDoc, writeBatch,
} from "firebase/firestore";

const matchId = "abcdefghijklmnopqrst";
const nextId = "abcdefghijklmnopqrs2";
const queuePath = "matchmaking/ticTacToe";
const empty = () => Object.fromEntries(Array.from({ length: 9 }, (_, i) => [i, ""]));
const rules = readFileSync(new URL("../firebase/firestore.rules", import.meta.url), "utf8");
let env;
const client = uid => env.authenticatedContext(uid, {
  name: uid, email: `${uid}@example.test`, firebase: { sign_in_provider: "google.com" },
}).firestore();
const identity = uid => ({ uid, displayName: uid, email: `${uid}@example.test`, photoUrl: "" });
const profile = uid => ({ ...identity(uid), role: "user", coins: 0, createdAt: serverTimestamp() });
const admin = fn => env.withSecurityRulesDisabled(c => fn(c.firestore()));
const createProfiles = () => admin(db =>
  Promise.all(["a", "b", "c", "d"].map(uid => setDoc(doc(db, "users", uid), profile(uid)))));
const get = async (db, path) => (await getDoc(doc(db, path))).data();

before(async () => {
  const databaseRules = readFileSync(new URL("../firebase/database.rules.json", import.meta.url), "utf8");
  env = await initializeTestEnvironment({
    projectId: "demo-turnix", firestore: { rules }, database: { rules: databaseRules },
  });
});
beforeEach(async () => { await env.clearFirestore(); });
after(async () => { await env?.cleanup(); });

function initial(x, o) {
  return {
    playerIds: [x, o], xUid: x, oUid: o, names: { [x]: x, [o]: o },
    board: empty(), turnUid: x, status: "active", winnerUid: null, revision: 0,
    lastCell: "", updatedAt: serverTimestamp(),
  };
}
async function retryQueueChange(block) {
  for (let retry = 0; retry < 3; retry++) {
    try { return await block(); }
    catch (error) {
      if (error.code !== "permission-denied") throw error;
      await new Promise(resolve => setTimeout(resolve, 40 + Math.random() * 100));
    }
  }
  return block();
}
const queueJoin = (db, uid, id) => retryQueueChange(() => joinOnce(db, uid, id));
const cancel = (db, uid) => retryQueueChange(() => cancelOnce(db, uid));

function joinOnce(db, uid, id = matchId) {
  return runTransaction(db, async tx => {
    const session = doc(db, "sessions", uid);
    const q = doc(db, queuePath);
    const [own, slot] = await Promise.all([tx.get(session), tx.get(q)]);
    if (own.data()?.state === "matched") {
      const old = await tx.get(doc(db, "matches", own.data().matchId));
      if (old.data()?.status === "active") return own.data().matchId;
    }
    const waiting = slot.data();
    if (!waiting || waiting.queuedAt.toMillis() <= Date.now() - 90_000) {
      tx.set(q, { uid, name: uid, queuedAt: serverTimestamp() });
      tx.set(session, { state: "waiting" });
      return null;
    }
    if (waiting.uid === uid) return null;
    tx.set(doc(db, "matches", id), initial(waiting.uid, uid));
    for (const p of [uid, waiting.uid]) tx.set(doc(db, "sessions", p), { state: "matched", matchId: id });
    tx.delete(q);
    return id;
  });
}
function cancelOnce(db, uid) {
  return runTransaction(db, async tx => {
    const session = doc(db, "sessions", uid);
    const q = doc(db, queuePath);
    const [own, slot] = await Promise.all([tx.get(session), tx.get(q)]);
    if (own.data()?.state === "matched") return own.data().matchId;
    if (own.data()?.state === "waiting") {
      if (slot.data()?.uid === uid) tx.delete(q);
      tx.set(session, { state: "idle" });
    }
    return null;
  });
}
async function pair() {
  await createProfiles();
  const a = client("a"), b = client("b");
  assert.equal(await queueJoin(a, "a"), null);
  assert.equal(await queueJoin(b, "b"), matchId);
  return { a, b };
}
function writeMove(writer, db, uid, id, previous, cell, status, { credit = status === "won", board = null, amount = 10, ledger = true } = {}) {
  const mark = previous.xUid === uid ? "X" : "O";
  const next = {
    board: board ?? { ...previous.board, [cell]: mark }, revision: previous.revision + 1,
    lastCell: String(cell), turnUid: status === "active" ? (mark === "X" ? previous.oUid : previous.xUid) : null,
    status, winnerUid: status === "won" ? uid : null, updatedAt: serverTimestamp(),
  };
  writer.update(doc(db, "matches", id), next);
  if (credit) {
    writer.update(doc(db, "users", uid), { coins: increment(amount), lastRewardMatchId: id });
    if (ledger) writer.set(doc(db, "users", uid, "coinTransactions", id),
      { amount, matchId: id, type: "online_win", createdAt: serverTimestamp() });
  }
}
async function play(db, uid, cell, status = "active", opts) {
  return runTransaction(db, async tx => {
    const previous = (await tx.get(doc(db, "matches", matchId))).data();
    writeMove(tx, db, uid, matchId, previous, cell, status, opts);
  });
}
async function lossless(uid) {
  const db = client(uid);
  assert.equal((await get(db, `users/${uid}`)).coins, 0);
  assert.equal((await getDocs(collection(db, `users/${uid}/coinTransactions`))).size, 0);
}
async function exit(db, revision, status) {
  return updateDoc(doc(db, "matches", matchId), {
    status, revision: revision + 1, updatedAt: serverTimestamp(), turnUid: null,
  });
}

test("Realtime Database denies reads and writes even with Google authentication", async () => {
  const db = env.authenticatedContext("a", { firebase: { sign_in_provider: "google.com" } }).database();
  await assertFails(readDatabase(ref(db, "matchmaking")));
  await assertFails(writeDatabase(ref(db, "matchmaking"), { uid: "a" }));
});

test("registration requires Google, verified identity, default role and zero balance", async () => {
  const a = client("a");
  const nonGoogle = env.authenticatedContext("a", { firebase: { sign_in_provider: "password" } }).firestore();
  await assertFails(setDoc(doc(nonGoogle, "users/a"), profile("a")));
  for (const change of [{ role: "admin" }, { coins: 10 }, { email: "forged@example.test" }]) {
    await assertFails(setDoc(doc(a, "users/a"), { ...profile("a"), ...change }));
  }
  await assertSucceeds(setDoc(doc(a, "users/a"), profile("a")));
  await assertFails(updateDoc(doc(a, "users/a"), { role: "admin" }));
  await assertFails(updateDoc(doc(a, "users/a"), { coins: 100 }));
  await assertFails(getDoc(doc(nonGoogle, "users/a")));
  await assertFails(getDoc(doc(client("b"), "users/a")));
  await assertFails(getDocs(collection(a, "users")));
});

test("concurrent joins create disjoint pairs and enforce private match/session reads", async () => {
  await createProfiles();
  const ids = [matchId, nextId, "abcdefghijklmnopqrs3", "abcdefghijklmnopqrs4"];
  const users = ["a", "b", "c", "d"];
  await Promise.all(users.map((uid, i) => queueJoin(client(uid), uid, ids[i])));
  const sessions = await Promise.all(users.map(uid => get(client(uid), `sessions/${uid}`)));
  assert.equal(new Set(sessions.map(s => s.matchId)).size, 2);
  for (const [i, uid] of users.entries()) {
    const db = client(uid), id = sessions[i].matchId;
    assert.equal(await queueJoin(db, uid, "abcdefghijklmnopqrs5"), id);
    const m = await get(db, `matches/${id}`);
    assert.equal(m.revision, 0);
    assert.equal(m.turnUid, m.xUid);
    assert.equal(m.playerIds.length, 2);
    const outsider = users.find(p => !m.playerIds.includes(p));
    await assertFails(getDoc(doc(client(outsider), "matches", id)));
    await assertFails(getDoc(doc(client(outsider), "sessions", uid)));
    await assertFails(getDocs(collection(db, "matches")));
  }
});

test("cancel and pair race leaves either a valid active match or a fresh waiter", async () => {
  await createProfiles();
  const a = client("a"), b = client("b");
  await queueJoin(a, "a");
  const [canceled, joined] = await Promise.all([cancel(a, "a"), queueJoin(b, "b")]);
  if (joined) {
    assert.equal(canceled, joined);
    assert.equal((await get(a, "sessions/a")).matchId, joined);
  } else {
    assert.equal(canceled, null);
    assert.equal((await get(a, "sessions/a")).state, "idle");
    assert.equal((await get(b, queuePath)).uid, "b");
  }
});

test("expired waiters cannot be paired and cannot cancel somebody else's slot", async () => {
  await createProfiles();
  const a = client("a"), b = client("b");
  await queueJoin(a, "a");
  await admin(db => updateDoc(doc(db, queuePath), { queuedAt: Timestamp.fromMillis(Date.now() - 95_000) }));
  assert.equal(await queueJoin(b, "b"), null);
  await cancel(a, "a");
  assert.equal((await get(b, queuePath)).uid, "b");
});

test("wrong player, occupied square, forged winner, extra cells and replay are denied", async () => {
  const { a, b } = await pair();
  const before = await get(a, `matches/${matchId}`);
  await assertFails(play(b, "b", 4));
  await assertFails(play(a, "a", 4, "won"));
  await assertFails(play(a, "a", 4, "active", { board: { ...before.board, 4: "X", 5: "X" } }));
  await assertSucceeds(play(a, "a", 4));
  await assertFails(play(b, "b", 4));
  const replay = writeBatch(a);
  writeMove(replay, a, "a", matchId, before, 0, "active");
  await assertFails(replay.commit());
  await assertFails(exit(client("c"), 1, "abandoned"));
  await assertFails(setDoc(doc(a, "sessions/a"), { state: "idle" }));
});

test("only a complete valid winning bundle credits the winner, even with concurrent retries", async () => {
  const { a, b } = await pair();
  await play(a, "a", 0); await play(b, "b", 3); await play(a, "a", 1); await play(b, "b", 4);
  await assertFails(play(a, "a", 2, "active"));
  await assertFails(play(a, "a", 2, "won", { credit: false }));
  await assertFails(play(a, "a", 2, "won", { ledger: false }));
  await assertFails(play(a, "a", 2, "won", { amount: 20 }));
  const attempts = await Promise.allSettled([play(a, "a", 2, "won"), play(a, "a", 2, "won")]);
  assert.equal(attempts.filter(x => x.status === "fulfilled").length, 1);
  assert.equal((await get(b, `matches/${matchId}`)).winnerUid, "a");
  assert.equal((await get(a, "users/a")).coins, 10);
  assert.equal((await getDocs(collection(a, "users/a/coinTransactions"))).size, 1);
  await assertFails(getDocs(collection(b, "users/a/coinTransactions")));
  await assertFails(play(a, "a", 2, "won"));
  await assertFails(updateDoc(doc(a, "users/a"), { coins: 20 }));
  await assertFails(setDoc(doc(a, "users/a"), profile("a")));
  await lossless("b");
  assert.equal(await queueJoin(a, "a", nextId), null);
  assert.equal(await queueJoin(b, "b", nextId), nextId);
});

test("both players receive an O victory through the match listener", { timeout: 15_000 }, async () => {
  const { a, b } = await pair();
  let unsubscribe = () => {};
  const terminal = new Promise((resolve, reject) => {
    unsubscribe = onSnapshot(doc(a, "matches", matchId), snapshot => {
      if (snapshot.data()?.status === "won") resolve(snapshot.data());
    }, reject);
  });
  try {
    await play(a, "a", 0); await play(b, "b", 3); await play(a, "a", 1);
    await play(b, "b", 4); await play(a, "a", 8); await play(b, "b", 5, "won");
    const result = await terminal;
    assert.equal(result.winnerUid, "b");
    assert.equal((await get(b, "users/b")).coins, 10);
    await lossless("a");
  } finally { unsubscribe(); }
});

test("draws, abandonment and server-enforced timeout never credit either player", async () => {
  let { a, b } = await pair();
  for (const [i, cell] of [0, 1, 2, 4, 3, 5, 7, 6, 8].entries()) {
    await play(i % 2 ? b : a, i % 2 ? "b" : "a", cell, i === 8 ? "draw" : "active");
  }
  assert.equal((await get(a, `matches/${matchId}`)).status, "draw");
  await lossless("a"); await lossless("b");
  await env.clearFirestore();
  ({ a, b } = await pair());
  await assertFails(exit(a, 0, "expired"));
  await assertSucceeds(exit(b, 0, "abandoned"));
  await lossless("a"); await lossless("b");
  await env.clearFirestore();
  ({ a, b } = await pair());
  await admin(db => updateDoc(doc(db, "matches", matchId), { updatedAt: Timestamp.fromMillis(Date.now() - 11_000) }));
  await assertFails(play(a, "a", 0));
  await assertSucceeds(exit(b, 0, "expired"));
  await lossless("a"); await lossless("b");
});

const arenaGames = {
  connect_four: { cells: Object.fromEntries(Array.from({length:30}, (_,i)=>[i,0])), stats: [] },
  hero_duel: { cells: {}, stats: [80,2,0,80,2,0] },
  number_duel: { cells: {}, stats: [0] },
  dots_and_boxes: { cells: Object.fromEntries(Array.from({length:12}, (_,i)=>[i,0])), stats: [0,0,0,0] },
};
function arenaInitial(game, x = "a", o = "b") {
  const { board, lastCell, ...base } = initial(x,o);
  return { ...base, gameId: game, rulesVersion: 1,
    ...(game === "mini_battleship" ?
      { phase:"setup", turnUid:null, setupAt:serverTimestamp(), ready:[false,false],
        pending:-1, shotsX:{}, shotsO:{}, hits:[0,0] } :
      { ...arenaGames[game], lastAction:-1,recent:[] }) };
}
async function searchGame(uid, game, id = matchId) {
  const db = client(uid);
  await retryQueueChange(() => runTransaction(db, async tx => {
    const slot = doc(db,"matchmaking",game);
    const queue = (await tx.get(slot)).data();
    const session = doc(db,"sessions",uid);
    if (!queue) {
      tx.set(slot,{uid,name:uid,queuedAt:serverTimestamp()});
      tx.set(session,{state:"waiting",gameId:game});
    } else {
      tx.set(doc(db,"matches",id),arenaInitial(game,queue.uid,uid));
      for (const p of [uid,queue.uid]) tx.set(doc(db,"sessions",p),{state:"matched",matchId:id});
      tx.delete(slot);
    }
  }));
}
async function arenaPair(game) {
  await createProfiles();
  await searchGame("a",game);
  await searchGame("b",game);
}
function arenaWrite(db,id,previous,action,patch,rewardUid) {
  const batch = writeBatch(db);
  batch.update(doc(db,"matches",id), {
    revision:previous.revision+1,lastAction:action,
    recent:[...previous.recent,action].slice(-4),updatedAt:serverTimestamp(),...patch,
  });
  if (rewardUid) {
    batch.update(doc(db,"users",rewardUid),{coins:increment(10),lastRewardMatchId:id});
    batch.set(doc(db,"users",rewardUid,"coinTransactions",id),{
      type:"online_win",gameId:previous.gameId,matchId:id,amount:10,createdAt:serverTimestamp(),
    });
  }
  return batch.commit();
}
const arenaGet = (db,id=matchId) => get(db,`matches/${id}`);
function coinClaim(db,uid,id,game) {
  const b = writeBatch(db);
  b.update(doc(db,"users",uid),{coins:increment(10),lastRewardMatchId:id});
  b.set(doc(db,"users",uid,"coinTransactions",id),
    {type:"online_win",amount:10,matchId:id,gameId:game,createdAt:serverTimestamp()});
  return b.commit();
}

test("games pair only within their queues with a global active session", async () => {
  await createProfiles();
  await searchGame("a","number_duel");
  await assertFails(searchGame("a","connect_four"));
  await searchGame("c","connect_four",nextId);
  await searchGame("b","number_duel");
  await searchGame("d","connect_four",nextId);
  assert.equal((await arenaGet(client("a"))).gameId,"number_duel");
  assert.equal((await arenaGet(client("c"),nextId)).gameId,"connect_four");
  await assertFails(searchGame("a","hero_duel"));
  await assertFails(getDoc(doc(client("a"),"matches",nextId)));
});

test("Number Duel rejects forged totals, overshoots and revision replay; exact 21 credits once", async () => {
  await arenaPair("number_duel");
  const a=client("a"), b=client("b");
  const start=await arenaGet(a);
  await assertFails(arenaWrite(a,matchId,start,4,{stats:[8],turnUid:"b"}));
  await assertFails(arenaWrite(b,matchId,start,4,{stats:[4],turnUid:"a"}));
  for (const [db,total,actor] of [[a,4,"a"],[b,8,"b"],[a,12,"a"],[b,16,"b"],[a,20,"a"]]) {
    const m=await arenaGet(db);
    await assertSucceeds(arenaWrite(db,matchId,m,4,{stats:[total],turnUid:actor === "a" ? "b" : "a"}));
  }
  const previous=await arenaGet(b);
  await assertFails(arenaWrite(b,matchId,previous,2,{stats:[22],status:"won",winnerUid:"b",turnUid:null},"b"));
  const final={stats:[21],status:"won",winnerUid:"b",turnUid:null};
  await assertFails(arenaWrite(b,matchId,previous,1,final));
  await assertSucceeds(arenaWrite(b,matchId,previous,1,final,"b"));
  await assertFails(arenaWrite(b,matchId,previous,1,final,"b"));
  await lossless("a");
});

test("Connect Four rejects floating/full drops and recognizes every winning window", async () => {
  await arenaPair("connect_four");
  const a=client("a");
  const initial=await arenaGet(a);
  await assertFails(arenaWrite(a,matchId,initial,0,{cells:{...initial.cells,0:1},turnUid:"b"}));
  await assertSucceeds(arenaWrite(a,matchId,initial,0,{cells:{...initial.cells,24:1},turnUid:"b"}));
  let windows=0;
  for (const [dr,dc] of [[0,1],[1,0],[1,1],[1,-1]]) {
    for (let row=0;row<5;row++) for (let col=0;col<6;col++) {
      if (row+dr*3>=5 || col+dc*3<0 || col+dc*3>=6) continue;
      const id=`connect${String(windows++).padStart(13,"0")}`;
      const cells={...initial.cells};
      const line=Array.from({length:4},(_,i)=>(row+i*dr)*6+col+i*dc);
      for (const cell of line) {
        cells[cell]=1;
        for (let support=cell+6;support<30;support+=6) if (!cells[support]) cells[support]=2;
      }
      const last=line[0]; cells[last]=0;
      await admin(db=>setDoc(doc(db,"matches",id),{...arenaInitial("connect_four"),cells,revision:12}));
      const before=await arenaGet(a,id);
      await assertSucceeds(arenaWrite(a,id,before,last%6,
        {cells:{...cells,[last]:1},status:"won",winnerUid:"a",turnUid:null},"a"));
    }
  }
  assert.equal(windows,39);
  const cells={...initial.cells};
  for(let i=0;i<30;i+=6) cells[i]=i%12===0?1:2;
  await admin(db=>setDoc(doc(db,"matches",matchId),{...arenaInitial("connect_four"),cells,revision:6}));
  await assertFails(arenaWrite(a,matchId,await arenaGet(a),0,{cells:{...cells,0:1},turnUid:"b"}));
});

test("Hero Duel validates guard, exact damage, energy and non-mover winner claims", async () => {
  await arenaPair("hero_duel");
  const a=client("a"), b=client("b");
  await assertFails(arenaWrite(a,matchId,await arenaGet(a),2,{stats:[90,1,0,80,2,0],turnUid:"b"}));
  await assertSucceeds(arenaWrite(a,matchId,await arenaGet(a),1,{stats:[80,2,1,80,2,0],turnUid:"b"}));
  await assertFails(arenaWrite(b,matchId,await arenaGet(b),0,{stats:[65,2,0,80,3,0],turnUid:"a"}));
  await assertSucceeds(arenaWrite(b,matchId,await arenaGet(b),0,{stats:[73,2,0,80,3,0],turnUid:"a"}));
  await admin(db=>updateDoc(doc(db,"matches",matchId),{revision:15,turnUid:"b",stats:[80,2,0,50,0,0]}));
  await assertFails(arenaWrite(b,matchId,await arenaGet(b),3,{stats:[56,2,0,50,-2,0],turnUid:null,status:"won",winnerUid:"a"}));
  await assertSucceeds(arenaWrite(b,matchId,await arenaGet(b),1,{stats:[80,2,0,50,0,1],turnUid:null,status:"won",winnerUid:"a"}));
  await assertFails(coinClaim(b,"b",matchId,"hero_duel"));
  await assertSucceeds(coinClaim(a,"a",matchId,"hero_duel"));
  await assertFails(coinClaim(a,"a",matchId,"hero_duel"));
  await lossless("b");
});

test("Dots & Boxes derives two newly closed boxes but still alternates", async () => {
  await arenaPair("dots_and_boxes");
  const a=client("a"), b=client("b");
  const edges={...arenaGames.dots_and_boxes.cells};
  for(const i of [0,1,2,3,6,8]) edges[i]=2;
  await admin(db=>updateDoc(doc(db,"matches",matchId),{cells:edges,revision:6}));
  const m=await arenaGet(a), cells={...edges,7:1};
  await assertFails(arenaWrite(a,matchId,m,7,{cells,stats:[1,0,0,0],turnUid:"b"}));
  await assertFails(arenaWrite(a,matchId,m,7,{cells,stats:[1,1,0,0],turnUid:"a"}));
  await assertSucceeds(arenaWrite(a,matchId,m,7,{cells,stats:[1,1,0,0],turnUid:"b"}));
  await assertFails(arenaWrite(b,matchId,await arenaGet(b),7,{cells,stats:[1,1,0,0],turnUid:"a"}));
});

async function place(db,uid,cells) {
  const m=await arenaGet(db);
  const b=writeBatch(db);
  const r=[...m.ready];
  r[uid===m.xUid?0:1]=true;
  b.set(doc(db,"matches",matchId,"placements",uid),{cells});
  b.update(doc(db,"matches",matchId),{ready:r,phase:r.every(Boolean)?"shot":"setup",
    turnUid:r.every(Boolean)?m.xUid:null,revision:m.revision+1,updatedAt:serverTimestamp()});
  return b.commit();
}
function fleetUpdate(db,m,patch) {
  return updateDoc(doc(db,"matches",matchId),{...patch,revision:m.revision+1,updatedAt:serverTimestamp()});
}
test("Battleship keeps fleets private and validates defender-only hit, timeout and winner claim", async () => {
  await arenaPair("mini_battleship");
  const a=client("a"), b=client("b");
  await assertFails(place(a,"a",[0,2,4,5]));
  await assertFails(place(a,"a",[0,1,1,2]));
  await assertSucceeds(place(a,"a",[0,1,4,5]));
  await assertSucceeds(place(b,"b",[2,3,6,7]));
  await assertFails(getDoc(doc(a,"matches",matchId,"placements","b")));
  await assertFails(getDocs(collection(a,"matches",matchId,"placements")));
  await assertFails(updateDoc(doc(a,"matches",matchId,"placements","a"),{cells:[1,2,5,6]}));
  assert.deepEqual((await get(a,`matches/${matchId}/placements/a`)).cells,[0,1,4,5]);
  const first=await arenaGet(a);
  await assertFails(fleetUpdate(a,first,{phase:"resolve",pending:2,shotsX:{2:2}}));
  await assertSucceeds(fleetUpdate(a,first,{phase:"resolve",pending:2}));
  const pending=await arenaGet(a);
  const hit={phase:"shot",pending:-1,turnUid:"b",shotsX:{2:2},hits:[1,0]};
  await assertFails(fleetUpdate(a,pending,hit));
  await assertFails(fleetUpdate(b,pending,{...hit, shotsX:{2:1},hits:[0,0]}));
  await assertSucceeds(fleetUpdate(b,pending,hit));
  await assertFails(fleetUpdate(b,pending,hit));
  await assertSucceeds(fleetUpdate(b,await arenaGet(b),{phase:"resolve",pending:10}));
  const miss=await arenaGet(a);
  await assertSucceeds(fleetUpdate(a,miss,{phase:"shot",pending:-1,turnUid:"a",shotsO:{10:1}}));
  await assertFails(fleetUpdate(a,await arenaGet(a),{phase:"resolve",pending:2}));
  await admin(db=>updateDoc(doc(db,"matches",matchId),{shotsX:{2:2,3:2,6:2},hits:[3,0]}));
  await assertSucceeds(fleetUpdate(a,await arenaGet(a),{phase:"resolve",pending:7}));
  const terminal=await arenaGet(b);
  await assertFails(coinClaim(a,"a",matchId,"mini_battleship"));
  await assertSucceeds(fleetUpdate(b,terminal,{phase:"terminal",pending:-1,turnUid:null,shotsX:{2:2,3:2,6:2,7:2},
    hits:[4,0],winnerUid:"a",status:"won"}));
  await assertSucceeds(coinClaim(a,"a",matchId,"mini_battleship"));
  await assertFails(coinClaim(a,"a",matchId,"mini_battleship"));
  await lossless("b");
  await env.clearFirestore();
  await arenaPair("mini_battleship");
  await admin(db=>updateDoc(doc(db,"matches",matchId),{setupAt:Timestamp.fromMillis(Date.now()-61_000)}));
  await assertFails(place(a,"a",[0,1,4,5]));
  await assertSucceeds(fleetUpdate(a,await arenaGet(a),{phase:"terminal",status:"expired",turnUid:null}));
  await lossless("a"); await lossless("b");
});

const istDay = time => Math.floor((time+19_800_000)/86_400_000);
function checkin(db,uid,day,streak,longest,override) {
  const cycle=(streak-1)%7+1, reward=override??(cycle===7?10:cycle);
  const b=writeBatch(db);
  b.update(doc(db,"users",uid),{coins:increment(reward),lastCheckinDay:day,lastCheckinAt:serverTimestamp(),
    currentStreak:streak,longestStreak:longest});
  b.set(doc(db,"users",uid,"coinTransactions",`checkin-${day}`),{
    type:"daily_checkin",day,cycle,amount:reward,createdAt:serverTimestamp(),
  });
  return b.commit();
}
test("check-in derives exact IST day, rolling amounts, longest streak and unique credit", async () => {
  await createProfiles();
  const a=client("a"), day=istDay(Date.now());
  await assertFails(checkin(a,"a",day+1,1,1));
  await assertFails(checkin(a,"a",day,1,1,10));
  let attempts=await Promise.allSettled([checkin(a,"a",day,1,1),checkin(a,"a",day,1,1)]);
  assert.equal(attempts.filter(x=>x.status==="fulfilled").length,1);
  assert.equal((await get(a,"users/a")).coins,1);
  for (let streak=2;streak<=14;streak++) {
    await admin(db=>updateDoc(doc(db,"users/a"),{lastCheckinDay:day-1,currentStreak:streak-1,longestStreak:streak-1}));
    await admin(db=>writeBatch(db).delete(doc(db,"users/a/coinTransactions",`checkin-${day}`)).commit());
    await assertSucceeds(checkin(a,"a",day,streak,streak));
    const event=await get(a,`users/a/coinTransactions/checkin-${day}`);
    assert.equal(event.amount,(streak%7===0?10:(streak-1)%7+1));
  }
  await admin(async db=>{
    const b=writeBatch(db);
    b.delete(doc(db,"users/a/coinTransactions",`checkin-${day}`));
    b.update(doc(db,"users/a"),{lastCheckinDay:day-2,currentStreak:14});
    await b.commit();
  });
  await assertFails(checkin(a,"a",day,1,1));
  await assertSucceeds(checkin(a,"a",day,1,14));
});
test("mission receipts require a genuine event; season XP is exact, current and coin-neutral", async () => {
  await createProfiles();
  const a=client("a"), day=istDay(Date.now()), period=`d-${day}`;
  const time=new Date(Date.now()+19_800_000);
  const season=`${time.getUTCFullYear()}-Q${Math.floor(time.getUTCMonth()/3)+1}`;
  const event=`checkin-${day}`;
  function apply(id,days=1,p=period) {
    const b=writeBatch(a);
    b.set(doc(a,"users/a/missionProgress",p),{scope:"d",event:id,days,wins:[0,0,0,0,0,0]});
    b.set(doc(a,"users/a/missionProgress",p,"applied",id),{at:serverTimestamp()});
    return b.commit();
  }
  function claim(n,xp,quarter=season) {
    const b=writeBatch(a), id=`${period}-${n}`;
    b.set(doc(a,"users/a/seasons",quarter),{xp,lastClaim:id});
    b.set(doc(a,"users/a/missionClaims",id),{scope:"d",n,season:quarter,xp,createdAt:serverTimestamp()});
    return b.commit();
  }
  await assertFails(apply(event));
  await assertSucceeds(checkin(a,"a",day,1,1));
  await assertFails(apply(event,2));
  await assertFails(apply(event,1,`d-${day-1}`));
  await assertFails(claim(0,20));
  await assertSucceeds(apply(event));
  await assertFails(apply(event,2));
  await assertFails(claim(1,60));
  await assertFails(claim(0,100));
  await assertFails(claim(0,20,"2020-Q1"));
  await assertSucceeds(claim(0,20));
  await assertFails(claim(0,20));
  assert.equal((await get(a,"users/a")).coins,1);
  assert.equal((await get(a,`users/a/seasons/${season}`)).xp,20);
});

test("a missing current match can be recovered without exposing another user's session", async () => {
  await createProfiles();
  await admin(db=>setDoc(doc(db,"sessions/a"),{state:"matched",matchId}));
  await assertSucceeds(getDoc(doc(client("a"),"matches",matchId)));
  await assertFails(getDoc(doc(client("b"),"matches",matchId)));
  await searchGame("a","number_duel");
  assert.equal((await get(client("a"),"sessions/a")).gameId,"number_duel");
});

test("Connect Four full-board draw and timeout cannot create wallet records", async () => {
  await arenaPair("connect_four");
  const a=client("a"), b=client("b"), pattern="122111211222122211121112121222";
  const full=Object.fromEntries([...pattern].map((c,i)=>[i,Number(c)]));
  await admin(db=>updateDoc(doc(db,"matches",matchId),{cells:{...full,1:0},revision:29,turnUid:"b"}));
  const before=await arenaGet(b);
  await assertFails(arenaWrite(b,matchId,before,1,{cells:full,status:"won",winnerUid:"b",turnUid:null},"b"));
  await assertSucceeds(arenaWrite(b,matchId,before,1,{cells:full,status:"draw",turnUid:null}));
  await lossless("a"); await lossless("b");
  await env.clearFirestore();
  await arenaPair("connect_four");
  await admin(db=>updateDoc(doc(db,"matches",matchId),{updatedAt:Timestamp.fromMillis(Date.now()-11_000)}));
  const stale=await arenaGet(a);
  await assertFails(arenaWrite(a,matchId,stale,0,{cells:{...stale.cells,24:1},turnUid:"b"}));
  await assertSucceeds(exit(a,0,"expired"));
  await lossless("a"); await lossless("b");
});

test("a stalled Battleship resolution expires without reward", async () => {
  await arenaPair("mini_battleship");
  const a=client("a"), b=client("b");
  await place(a,"a",[0,1,4,5]); await place(b,"b",[2,3,6,7]);
  await fleetUpdate(a,await arenaGet(a),{phase:"resolve",pending:2});
  await assertFails(fleetUpdate(a,await arenaGet(a),{phase:"terminal",status:"expired",turnUid:null}));
  await admin(db=>updateDoc(doc(db,"matches",matchId),{updatedAt:Timestamp.fromMillis(Date.now()-11_000)}));
  const stalled=await arenaGet(a);
  await assertFails(fleetUpdate(b,stalled,{phase:"shot",pending:-1,turnUid:"b",shotsX:{2:2},hits:[1,0]}));
  await assertSucceeds(fleetUpdate(a,stalled,{phase:"terminal",status:"expired",turnUid:null}));
  await assertFails(coinClaim(a,"a",matchId,"mini_battleship"));
  await lossless("a"); await lossless("b");
});

test("weekly distinct-game XP counts distinct verified games, not duplicate wins or unplayed games", async () => {
  await createProfiles();
  const a=client("a"), now=Date.now(), day=istDay(now), date=new Date(now+19_800_000);
  const month=Math.floor(date.getUTCMonth()/3)*3;
  const quarter=Math.floor(month/3)+1;
  const start=Math.max(day-(day+3)%7,Date.UTC(date.getUTCFullYear(),month,1)/86_400_000);
  const period=`w-${start}`;
  const season=`${date.getUTCFullYear()}-Q${quarter}`;
  await admin(async db=>{
    for (const [i,game] of ["tic_tac_toe","connect_four","connect_four","hero_duel"].entries()) {
      await setDoc(doc(db,"users/a/coinTransactions",`event${i}`),{
        type:"online_win",gameId:game,matchId:`event${i}`,amount:10,createdAt:Timestamp.fromMillis(now),
      });
    }
    await setDoc(doc(db,"users/a/seasons","2020-Q1"),{xp:900,lastClaim:"prior"});
  });
  async function apply(i,wins) {
    const b=writeBatch(a), event=`event${i}`;
    b.set(doc(a,"users/a/missionProgress",period),{scope:"w",event,days:0,wins});
    b.set(doc(a,"users/a/missionProgress",period,"applied",event),{at:serverTimestamp()});
    return b.commit();
  }
  function claim() {
    const b=writeBatch(a), id=`${period}-2`;
    b.set(doc(a,"users/a/seasons",season),{xp:150,lastClaim:id});
    b.set(doc(a,"users/a/missionClaims",id),{scope:"w",n:2,season,xp:150,createdAt:serverTimestamp()});
    return b.commit();
  }
  await assertSucceeds(apply(0,[1,0,0,0,0,0]));
  await assertSucceeds(apply(1,[1,1,0,0,0,0]));
  await assertFails(apply(2,[1,1,1,0,0,0]));
  await assertSucceeds(apply(2,[1,2,0,0,0,0]));
  await assertFails(claim());
  await assertSucceeds(apply(3,[1,2,1,0,0,0]));
  await assertSucceeds(claim());
  await assertFails(updateDoc(doc(a,"users/a/seasons/2020-Q1"),{xp:1500}));
  assert.equal((await get(a,"users/a/seasons/2020-Q1")).xp,900);
  assert.equal((await get(a,"users/a")).coins,0);
});
