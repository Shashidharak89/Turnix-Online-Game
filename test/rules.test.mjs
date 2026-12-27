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
