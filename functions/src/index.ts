import {callableOptions, guardedCaller} from './security.js';
import {initializeApp} from 'firebase-admin/app';
import {FieldValue, Timestamp as FirebaseTimestamp, getFirestore} from 'firebase-admin/firestore';
import {onCall, HttpsError} from 'firebase-functions/v2/https';
import {setGlobalOptions} from 'firebase-functions/v2';
import {settleReward} from './rewards.js';
import {getDatabase} from 'firebase-admin/database';
import {onDocumentWritten} from 'firebase-functions/v2/firestore';
import {games, replay, submitMove, validFleet, InvalidMove, type Game, type Move, type Fleets} from './games.js';
initializeApp();
setGlobalOptions({region:'asia-southeast1', minInstances:0, maxInstances:5, memory:'256MiB', timeoutSeconds:30});
const db=getFirestore();
export {claimMissionReward, refreshSeasonArchive} from './progression.js';
export {getDailyCheckIn, claimDailyCheckIn} from './checkin.js';
export {getReferralCode, attachReferral, administerReferral, getReferralHistory} from './referrals.js';
export {getPublicPlayer, findPublicPlayer, listFriends, listFriendRequests, sendFriendRequest,
  respondFriendRequest, cancelFriendRequest, removeFriend, blockPlayer, createPrivateRoom,
  joinPrivateRoom, setPrivateRoomReady, createFriendChallenge, respondFriendChallenge,
  cancelFriendChallenge, listSentChallenges, requestRematch, respondRematch, registerNotificationToken,
  setNotificationPreferences, listNotifications, markNotificationsRead, publishAnnouncement} from './social.js';

const sessions = db.collection('onlineSessions');
const matches = db.collection('onlineMatches');
const fleets = db.collection('onlineFleets');
const callable = callableOptions;
function initialState(game: Game, players: [string, string]) {
  const {shots, hits, ...state} = replay(game, players, []);
  return state;
}

function matchId(value: unknown): string {
  if (typeof value !== 'string' || !/^[A-Za-z0-9_-]{8,128}$/.test(value)) {
    throw new HttpsError('invalid-argument', 'Invalid match ID');
  }
  return value;
}

export const createOnlineMatch = onCall(callable, async req => {
  const uid = await guardedCaller(req, 'matchmaking');
  const game = (req.data?.game === 'tic_tac_toe' ? 'ticTacToe' : req.data?.game) as Game;
  if (!games.includes(game)) throw new HttpsError('invalid-argument', 'Unsupported game');
  const queue = db.doc(`onlineQueues/${game}`);
  const match = matches.doc();
  return db.runTransaction(async tx => {
    const now = Date.now();
    const [own, slot, profile] = await tx.getAll(sessions.doc(uid), queue, db.doc(`users/${uid}`));
    if (!profile.exists) throw new HttpsError('failed-precondition', 'Profile not initialized');
    const existing = own.get('matchId');
    if (existing) {
      const current = await tx.get(matches.doc(existing));
      if (current.get('status') === 'active' && current.get('deadlineMs') > now) {
        return {state: 'matched', matchId: existing};
      }
      if (current.get('status') === 'active') {
        tx.update(current.ref, {status: 'expired', version: current.get('version') + 1});
        return {state: 'matched', matchId: existing};
      }
    }
    const other = slot.get('uid');
    if (typeof other === 'string' && other !== uid && slot.get('expiresAt') > now) {
      const [waiting, opponent] = await tx.getAll(sessions.doc(other), db.doc(`users/${other}`));
      if (opponent.exists && waiting.get('state') === 'waiting' && waiting.get('game') === game &&
          waiting.get('expiresAt') > now) {
        const players: [string, string] = [other, uid];
        const setup = game === 'mini_battleship';
        tx.create(match, {
          protocolVersion: 1, mode:'random', game, playerIds: players, names: {[other]: opponent.get('displayName') ?? 'Player',
            [uid]: profile.get('displayName') ?? 'Player'}, status: 'active',
          version: 0, moves: [], ready: [false, false],
          gameState: setup ? null : initialState(game, players),
          deadlineMs: now + (setup ? 60_000 : 30_000),
        });
        for (const player of players) tx.set(sessions.doc(player), {state: 'matched', matchId: match.id});
        tx.delete(queue);
        return {state: 'matched', matchId: match.id};
      }
    }
    const expiry = now + 60_000;
    tx.set(queue, {uid, expiresAt: expiry});
    tx.set(sessions.doc(uid), {state: 'waiting', game, expiresAt: expiry,
      purgeAfter: FirebaseTimestamp.fromMillis(expiry + 86_400_000)});
    return {state: 'waiting', expiresAt: expiry};
  });
});

export const cancelOnlineSearch = onCall(callable, async req => {
  const uid = await guardedCaller(req, 'matchmaking');
  return db.runTransaction(async tx => {
    const own = await tx.get(sessions.doc(uid));
    if (own.get('state') === 'matched') return {state: 'matched', matchId: own.get('matchId')};
    if (own.get('state') === 'waiting') {
      const queue = await tx.get(db.doc(`onlineQueues/${own.get('game')}`));
      if (queue.get('uid') === uid) tx.delete(queue.ref);
      tx.delete(own.ref);
    }
    return {state: 'idle'};
  });
});

function participant(snap: FirebaseFirestore.DocumentSnapshot, uid: string): [string, string] {
  const players = snap.get('playerIds') as [string, string] | undefined;
  if (!players?.includes(uid)) throw new HttpsError('permission-denied', 'Match unavailable');
  return players;
}

export const placeOnlineFleet = onCall(callable, async req => {
  const uid = await guardedCaller(req, 'gameplay');
  const id = matchId(req.data?.matchId);
  const cells: unknown = req.data?.cells;
  if (!Array.isArray(cells) || cells.length !== 4) throw new HttpsError('invalid-argument', 'Invalid fleet');
  const layout: Fleets[number] = [[cells[0], cells[1]], [cells[2], cells[3]]];
  if (!validFleet(layout)) throw new HttpsError('invalid-argument', 'Invalid fleet');
  await db.runTransaction(async tx => {
    const [match, own] = await tx.getAll(matches.doc(id), fleets.doc(id).collection('players').doc(uid));
    const players = participant(match, uid);
    if (match.get('game') !== 'mini_battleship') throw new HttpsError('failed-precondition', 'Wrong game');
    if (own.exists && JSON.stringify(own.get('cells')) === JSON.stringify(cells)) return;
    if (own.exists || match.get('status') !== 'active' || match.get('deadlineMs') <= Date.now()) {
      throw new HttpsError('failed-precondition', 'Fleet placement closed');
    }
    const ready = [...match.get('ready')] as boolean[];
    ready[players.indexOf(uid)] = true;
    tx.create(own.ref, {cells});
    tx.update(match.ref, {
      ready, version: match.get('version') + 1,
      ...(ready.every(Boolean) ? {deadlineMs: Date.now() + 30_000,
        gameState: {sequence: 0, nextUid: players[0]}} : {}),
    });
  });
});

export const submitOnlineMove = onCall(callable, async req => {
  const uid = await guardedCaller(req, 'gameplay');
  const id = matchId(req.data?.matchId);
  const {action, sequence} = req.data ?? {};
  if (!Number.isSafeInteger(action) || action < 0 || action > 15 ||
      !Number.isSafeInteger(sequence) || sequence < 1 || sequence > 32) {
    throw new HttpsError('invalid-argument', 'Invalid move');
  }
  const completedAt = Date.now();
  return db.runTransaction(async tx => {
    const match = await tx.get(matches.doc(id));
    const players = participant(match, uid);
    const log = match.get('moves') as Move[];
    const prior = log[sequence - 1];
    if (prior?.uid === uid && prior.action === action) return match.get('gameState');
    if (match.get('status') !== 'active' || match.get('deadlineMs') <= Date.now() || !match.get('gameState')) {
      throw new HttpsError('failed-precondition', 'Match is not accepting moves');
    }
    const game = match.get('game') as Game;
    const layouts = await readLayouts(tx, id, game, players);
    try {
      const {state, log: moves} = submitMove(game, players, log, uid, sequence, action, layouts);
      const {shots, hits, ...publicState} = state;
      const gameState = {...publicState, recent: moves.slice(-4).map(move => move.action),
        shotsX: Object.fromEntries(shots[0].map(cell => [cell, hits[0].includes(cell) ? 2 : 1])),
        shotsO: Object.fromEntries(shots[1].map(cell => [cell, hits[1].includes(cell) ? 2 : 1]))};
      if (state.ended && match.get('protocolVersion') === 1 && match.get('mode') === 'random')
        await settleReward(tx, match, uid, moves, layouts, completedAt);
      tx.update(match.ref, {moves, gameState, version: match.get('version') + 1,
        deadlineMs: Date.now() + 30_000, ...(state.ended ? {completedAt: FieldValue.serverTimestamp()} : {}),
        status: state.winnerUid ? 'won' : state.ended ? 'draw' : 'active'});
      return gameState;
    } catch (error) {
      if (error instanceof InvalidMove) throw new HttpsError('failed-precondition', error.message);
      throw error;
    }
  });
});

async function readLayouts(tx: FirebaseFirestore.Transaction, id: string, game: Game, players: [string, string]): Promise<Fleets | undefined> {
  if (game !== 'mini_battleship') return undefined;
  const docs = await tx.getAll(...players.map(player => fleets.doc(id).collection('players').doc(player)));
  const layout = (index: number): Fleets[number] => {
    const cells = docs[index].get('cells');
    if (!Array.isArray(cells) || cells.length !== 4) throw new HttpsError('failed-precondition', 'Fleet unavailable');
    return [[cells[0], cells[1]], [cells[2], cells[3]]];
  };
  return [layout(0), layout(1)];
}

export const onOnlineMatchFinalized = onCall(callable, async req => {
  const uid = await guardedCaller(req, 'economy');
  const id = matchId(req.data?.matchId);
  return db.runTransaction(async tx => {
    const match = await tx.get(matches.doc(id));
    const players = participant(match, uid);
    if (!['won', 'draw'].includes(match.get('status'))) {
      throw new HttpsError('failed-precondition', 'Match is incomplete or ineligible');
    }
    if (match.get('mode') !== 'random') return {amount:0};
    const layouts = await readLayouts(tx, id, match.get('game'), players);
    try {
      const recordedAt = match.get('completedAt');
      if (!recordedAt) throw new HttpsError('failed-precondition', 'Missing completion timestamp');
      const reward = await settleReward(tx, match, uid, match.get('moves'), layouts, recordedAt.toMillis());
      if (!match.get('reward')) tx.update(match.ref, {version: match.get('version') + 1});
      return {amount: reward.winnerUid === uid ? reward.amount : 0};
    } catch (error) {
      if (error instanceof InvalidMove) throw new HttpsError('failed-precondition', error.message);
      throw error;
    }
  });
});

export const leaveOnlineMatch = onCall(callable, async req => {
  const uid = await guardedCaller(req, 'matchmaking');
  const id = matchId(req.data?.matchId);
  await db.runTransaction(async tx => {
    const match = await tx.get(matches.doc(id));
    participant(match, uid);
    if (match.get('status') !== 'active') return;
    const expired = match.get('deadlineMs') <= Date.now();
    if (req.data?.timeout === true && !expired) throw new HttpsError('failed-precondition', 'Match is still active');
    tx.update(match.ref, {status: expired ? 'expired' : 'abandoned', version: match.get('version') + 1});
  });
});

export const mirrorOnlineMatch = onDocumentWritten({document: 'onlineMatches/{id}', retry: true}, async event => {
  const match = event.data?.after;
  if (!match?.exists) return;
  const {game, playerIds, names, status, ready, gameState, version, deadlineMs, reward} = match.data()!;
  const members = Object.fromEntries(playerIds.map((uid: string) => [uid, true]));
  await getDatabase().ref(`authoritativeMatches/${event.params.id}`).transaction(current =>
    current && current.version >= version ? undefined :
      {game, playerIds, members, names, status, ready, gameState, version, deadlineMs, reward: reward ?? null});
});
