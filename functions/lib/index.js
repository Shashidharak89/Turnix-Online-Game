"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.mirrorOnlineMatch = exports.leaveOnlineMatch = exports.onOnlineMatchFinalized = exports.submitOnlineMove = exports.placeOnlineFleet = exports.cancelOnlineSearch = exports.createOnlineMatch = exports.publishAnnouncement = exports.markNotificationsRead = exports.listNotifications = exports.setNotificationPreferences = exports.registerNotificationToken = exports.respondRematch = exports.requestRematch = exports.listSentChallenges = exports.cancelFriendChallenge = exports.respondFriendChallenge = exports.createFriendChallenge = exports.setPrivateRoomReady = exports.joinPrivateRoom = exports.createPrivateRoom = exports.blockPlayer = exports.removeFriend = exports.cancelFriendRequest = exports.respondFriendRequest = exports.sendFriendRequest = exports.listFriendRequests = exports.listFriends = exports.findPublicPlayer = exports.getPublicPlayer = exports.getReferralHistory = exports.administerReferral = exports.attachReferral = exports.getReferralCode = exports.claimDailyCheckIn = exports.getDailyCheckIn = exports.refreshSeasonArchive = exports.claimMissionReward = void 0;
const security_js_1 = require("./security.js");
const app_1 = require("firebase-admin/app");
const firestore_1 = require("firebase-admin/firestore");
const https_1 = require("firebase-functions/v2/https");
const v2_1 = require("firebase-functions/v2");
const rewards_js_1 = require("./rewards.js");
const database_1 = require("firebase-admin/database");
const firestore_2 = require("firebase-functions/v2/firestore");
const games_js_1 = require("./games.js");
(0, app_1.initializeApp)();
(0, v2_1.setGlobalOptions)({ region: 'asia-southeast1', minInstances: 0, maxInstances: 5, memory: '256MiB', timeoutSeconds: 30 });
const db = (0, firestore_1.getFirestore)();
var progression_js_1 = require("./progression.js");
Object.defineProperty(exports, "claimMissionReward", { enumerable: true, get: function () { return progression_js_1.claimMissionReward; } });
Object.defineProperty(exports, "refreshSeasonArchive", { enumerable: true, get: function () { return progression_js_1.refreshSeasonArchive; } });
var checkin_js_1 = require("./checkin.js");
Object.defineProperty(exports, "getDailyCheckIn", { enumerable: true, get: function () { return checkin_js_1.getDailyCheckIn; } });
Object.defineProperty(exports, "claimDailyCheckIn", { enumerable: true, get: function () { return checkin_js_1.claimDailyCheckIn; } });
var referrals_js_1 = require("./referrals.js");
Object.defineProperty(exports, "getReferralCode", { enumerable: true, get: function () { return referrals_js_1.getReferralCode; } });
Object.defineProperty(exports, "attachReferral", { enumerable: true, get: function () { return referrals_js_1.attachReferral; } });
Object.defineProperty(exports, "administerReferral", { enumerable: true, get: function () { return referrals_js_1.administerReferral; } });
Object.defineProperty(exports, "getReferralHistory", { enumerable: true, get: function () { return referrals_js_1.getReferralHistory; } });
var social_js_1 = require("./social.js");
Object.defineProperty(exports, "getPublicPlayer", { enumerable: true, get: function () { return social_js_1.getPublicPlayer; } });
Object.defineProperty(exports, "findPublicPlayer", { enumerable: true, get: function () { return social_js_1.findPublicPlayer; } });
Object.defineProperty(exports, "listFriends", { enumerable: true, get: function () { return social_js_1.listFriends; } });
Object.defineProperty(exports, "listFriendRequests", { enumerable: true, get: function () { return social_js_1.listFriendRequests; } });
Object.defineProperty(exports, "sendFriendRequest", { enumerable: true, get: function () { return social_js_1.sendFriendRequest; } });
Object.defineProperty(exports, "respondFriendRequest", { enumerable: true, get: function () { return social_js_1.respondFriendRequest; } });
Object.defineProperty(exports, "cancelFriendRequest", { enumerable: true, get: function () { return social_js_1.cancelFriendRequest; } });
Object.defineProperty(exports, "removeFriend", { enumerable: true, get: function () { return social_js_1.removeFriend; } });
Object.defineProperty(exports, "blockPlayer", { enumerable: true, get: function () { return social_js_1.blockPlayer; } });
Object.defineProperty(exports, "createPrivateRoom", { enumerable: true, get: function () { return social_js_1.createPrivateRoom; } });
Object.defineProperty(exports, "joinPrivateRoom", { enumerable: true, get: function () { return social_js_1.joinPrivateRoom; } });
Object.defineProperty(exports, "setPrivateRoomReady", { enumerable: true, get: function () { return social_js_1.setPrivateRoomReady; } });
Object.defineProperty(exports, "createFriendChallenge", { enumerable: true, get: function () { return social_js_1.createFriendChallenge; } });
Object.defineProperty(exports, "respondFriendChallenge", { enumerable: true, get: function () { return social_js_1.respondFriendChallenge; } });
Object.defineProperty(exports, "cancelFriendChallenge", { enumerable: true, get: function () { return social_js_1.cancelFriendChallenge; } });
Object.defineProperty(exports, "listSentChallenges", { enumerable: true, get: function () { return social_js_1.listSentChallenges; } });
Object.defineProperty(exports, "requestRematch", { enumerable: true, get: function () { return social_js_1.requestRematch; } });
Object.defineProperty(exports, "respondRematch", { enumerable: true, get: function () { return social_js_1.respondRematch; } });
Object.defineProperty(exports, "registerNotificationToken", { enumerable: true, get: function () { return social_js_1.registerNotificationToken; } });
Object.defineProperty(exports, "setNotificationPreferences", { enumerable: true, get: function () { return social_js_1.setNotificationPreferences; } });
Object.defineProperty(exports, "listNotifications", { enumerable: true, get: function () { return social_js_1.listNotifications; } });
Object.defineProperty(exports, "markNotificationsRead", { enumerable: true, get: function () { return social_js_1.markNotificationsRead; } });
Object.defineProperty(exports, "publishAnnouncement", { enumerable: true, get: function () { return social_js_1.publishAnnouncement; } });
const sessions = db.collection('onlineSessions');
const matches = db.collection('onlineMatches');
const fleets = db.collection('onlineFleets');
const callable = security_js_1.callableOptions;
function initialState(game, players) {
    const { shots, hits, ...state } = (0, games_js_1.replay)(game, players, []);
    return state;
}
function matchId(value) {
    if (typeof value !== 'string' || !/^[A-Za-z0-9_-]{8,128}$/.test(value)) {
        throw new https_1.HttpsError('invalid-argument', 'Invalid match ID');
    }
    return value;
}
exports.createOnlineMatch = (0, https_1.onCall)(callable, async (req) => {
    const uid = await (0, security_js_1.guardedCaller)(req, 'matchmaking');
    const game = (req.data?.game === 'tic_tac_toe' ? 'ticTacToe' : req.data?.game);
    if (!games_js_1.games.includes(game))
        throw new https_1.HttpsError('invalid-argument', 'Unsupported game');
    const queue = db.doc(`onlineQueues/${game}`);
    const match = matches.doc();
    return db.runTransaction(async (tx) => {
        const now = Date.now();
        const [own, slot, profile] = await tx.getAll(sessions.doc(uid), queue, db.doc(`users/${uid}`));
        if (!profile.exists)
            throw new https_1.HttpsError('failed-precondition', 'Profile not initialized');
        const existing = own.get('matchId');
        if (existing) {
            const current = await tx.get(matches.doc(existing));
            if (current.get('status') === 'active' && current.get('deadlineMs') > now) {
                return { state: 'matched', matchId: existing };
            }
            if (current.get('status') === 'active') {
                tx.update(current.ref, { status: 'expired', version: current.get('version') + 1 });
                return { state: 'matched', matchId: existing };
            }
        }
        const other = slot.get('uid');
        if (typeof other === 'string' && other !== uid && slot.get('expiresAt') > now) {
            const [waiting, opponent] = await tx.getAll(sessions.doc(other), db.doc(`users/${other}`));
            if (opponent.exists && waiting.get('state') === 'waiting' && waiting.get('game') === game &&
                waiting.get('expiresAt') > now) {
                const players = [other, uid];
                const setup = game === 'mini_battleship';
                tx.create(match, {
                    protocolVersion: 1, mode: 'random', game, playerIds: players, names: { [other]: opponent.get('displayName') ?? 'Player',
                        [uid]: profile.get('displayName') ?? 'Player' }, status: 'active',
                    version: 0, moves: [], ready: [false, false],
                    gameState: setup ? null : initialState(game, players),
                    deadlineMs: now + (setup ? 60_000 : 30_000),
                });
                for (const player of players)
                    tx.set(sessions.doc(player), { state: 'matched', matchId: match.id });
                tx.delete(queue);
                return { state: 'matched', matchId: match.id };
            }
        }
        const expiry = now + 60_000;
        tx.set(queue, { uid, expiresAt: expiry });
        tx.set(sessions.doc(uid), { state: 'waiting', game, expiresAt: expiry,
            purgeAfter: firestore_1.Timestamp.fromMillis(expiry + 86_400_000) });
        return { state: 'waiting', expiresAt: expiry };
    });
});
exports.cancelOnlineSearch = (0, https_1.onCall)(callable, async (req) => {
    const uid = await (0, security_js_1.guardedCaller)(req, 'matchmaking');
    return db.runTransaction(async (tx) => {
        const own = await tx.get(sessions.doc(uid));
        if (own.get('state') === 'matched')
            return { state: 'matched', matchId: own.get('matchId') };
        if (own.get('state') === 'waiting') {
            const queue = await tx.get(db.doc(`onlineQueues/${own.get('game')}`));
            if (queue.get('uid') === uid)
                tx.delete(queue.ref);
            tx.delete(own.ref);
        }
        return { state: 'idle' };
    });
});
function participant(snap, uid) {
    const players = snap.get('playerIds');
    if (!players?.includes(uid))
        throw new https_1.HttpsError('permission-denied', 'Match unavailable');
    return players;
}
exports.placeOnlineFleet = (0, https_1.onCall)(callable, async (req) => {
    const uid = await (0, security_js_1.guardedCaller)(req, 'gameplay');
    const id = matchId(req.data?.matchId);
    const cells = req.data?.cells;
    if (!Array.isArray(cells) || cells.length !== 4)
        throw new https_1.HttpsError('invalid-argument', 'Invalid fleet');
    const layout = [[cells[0], cells[1]], [cells[2], cells[3]]];
    if (!(0, games_js_1.validFleet)(layout))
        throw new https_1.HttpsError('invalid-argument', 'Invalid fleet');
    await db.runTransaction(async (tx) => {
        const [match, own] = await tx.getAll(matches.doc(id), fleets.doc(id).collection('players').doc(uid));
        const players = participant(match, uid);
        if (match.get('game') !== 'mini_battleship')
            throw new https_1.HttpsError('failed-precondition', 'Wrong game');
        if (own.exists && JSON.stringify(own.get('cells')) === JSON.stringify(cells))
            return;
        if (own.exists || match.get('status') !== 'active' || match.get('deadlineMs') <= Date.now()) {
            throw new https_1.HttpsError('failed-precondition', 'Fleet placement closed');
        }
        const ready = [...match.get('ready')];
        ready[players.indexOf(uid)] = true;
        tx.create(own.ref, { cells });
        tx.update(match.ref, {
            ready, version: match.get('version') + 1,
            ...(ready.every(Boolean) ? { deadlineMs: Date.now() + 30_000,
                gameState: { sequence: 0, nextUid: players[0] } } : {}),
        });
    });
});
exports.submitOnlineMove = (0, https_1.onCall)(callable, async (req) => {
    const uid = await (0, security_js_1.guardedCaller)(req, 'gameplay');
    const id = matchId(req.data?.matchId);
    const { action, sequence } = req.data ?? {};
    if (!Number.isSafeInteger(action) || action < 0 || action > 15 ||
        !Number.isSafeInteger(sequence) || sequence < 1 || sequence > 32) {
        throw new https_1.HttpsError('invalid-argument', 'Invalid move');
    }
    const completedAt = Date.now();
    return db.runTransaction(async (tx) => {
        const match = await tx.get(matches.doc(id));
        const players = participant(match, uid);
        const log = match.get('moves');
        const prior = log[sequence - 1];
        if (prior?.uid === uid && prior.action === action)
            return match.get('gameState');
        if (match.get('status') !== 'active' || match.get('deadlineMs') <= Date.now() || !match.get('gameState')) {
            throw new https_1.HttpsError('failed-precondition', 'Match is not accepting moves');
        }
        const game = match.get('game');
        const layouts = await readLayouts(tx, id, game, players);
        try {
            const { state, log: moves } = (0, games_js_1.submitMove)(game, players, log, uid, sequence, action, layouts);
            const { shots, hits, ...publicState } = state;
            const gameState = { ...publicState, recent: moves.slice(-4).map(move => move.action),
                shotsX: Object.fromEntries(shots[0].map(cell => [cell, hits[0].includes(cell) ? 2 : 1])),
                shotsO: Object.fromEntries(shots[1].map(cell => [cell, hits[1].includes(cell) ? 2 : 1])) };
            if (state.ended && match.get('protocolVersion') === 1 && match.get('mode') === 'random')
                await (0, rewards_js_1.settleReward)(tx, match, uid, moves, layouts, completedAt);
            tx.update(match.ref, { moves, gameState, version: match.get('version') + 1,
                deadlineMs: Date.now() + 30_000, ...(state.ended ? { completedAt: firestore_1.FieldValue.serverTimestamp() } : {}),
                status: state.winnerUid ? 'won' : state.ended ? 'draw' : 'active' });
            return gameState;
        }
        catch (error) {
            if (error instanceof games_js_1.InvalidMove)
                throw new https_1.HttpsError('failed-precondition', error.message);
            throw error;
        }
    });
});
async function readLayouts(tx, id, game, players) {
    if (game !== 'mini_battleship')
        return undefined;
    const docs = await tx.getAll(...players.map(player => fleets.doc(id).collection('players').doc(player)));
    const layout = (index) => {
        const cells = docs[index].get('cells');
        if (!Array.isArray(cells) || cells.length !== 4)
            throw new https_1.HttpsError('failed-precondition', 'Fleet unavailable');
        return [[cells[0], cells[1]], [cells[2], cells[3]]];
    };
    return [layout(0), layout(1)];
}
exports.onOnlineMatchFinalized = (0, https_1.onCall)(callable, async (req) => {
    const uid = await (0, security_js_1.guardedCaller)(req, 'economy');
    const id = matchId(req.data?.matchId);
    return db.runTransaction(async (tx) => {
        const match = await tx.get(matches.doc(id));
        const players = participant(match, uid);
        if (!['won', 'draw'].includes(match.get('status'))) {
            throw new https_1.HttpsError('failed-precondition', 'Match is incomplete or ineligible');
        }
        if (match.get('mode') !== 'random')
            return { amount: 0 };
        const layouts = await readLayouts(tx, id, match.get('game'), players);
        try {
            const recordedAt = match.get('completedAt');
            if (!recordedAt)
                throw new https_1.HttpsError('failed-precondition', 'Missing completion timestamp');
            const reward = await (0, rewards_js_1.settleReward)(tx, match, uid, match.get('moves'), layouts, recordedAt.toMillis());
            if (!match.get('reward'))
                tx.update(match.ref, { version: match.get('version') + 1 });
            return { amount: reward.winnerUid === uid ? reward.amount : 0 };
        }
        catch (error) {
            if (error instanceof games_js_1.InvalidMove)
                throw new https_1.HttpsError('failed-precondition', error.message);
            throw error;
        }
    });
});
exports.leaveOnlineMatch = (0, https_1.onCall)(callable, async (req) => {
    const uid = await (0, security_js_1.guardedCaller)(req, 'matchmaking');
    const id = matchId(req.data?.matchId);
    await db.runTransaction(async (tx) => {
        const match = await tx.get(matches.doc(id));
        participant(match, uid);
        if (match.get('status') !== 'active')
            return;
        const expired = match.get('deadlineMs') <= Date.now();
        if (req.data?.timeout === true && !expired)
            throw new https_1.HttpsError('failed-precondition', 'Match is still active');
        tx.update(match.ref, { status: expired ? 'expired' : 'abandoned', version: match.get('version') + 1 });
    });
});
exports.mirrorOnlineMatch = (0, firestore_2.onDocumentWritten)({ document: 'onlineMatches/{id}', retry: true }, async (event) => {
    const match = event.data?.after;
    if (!match?.exists)
        return;
    const { game, playerIds, names, status, ready, gameState, version, deadlineMs, reward } = match.data();
    const members = Object.fromEntries(playerIds.map((uid) => [uid, true]));
    await (0, database_1.getDatabase)().ref(`authoritativeMatches/${event.params.id}`).transaction(current => current && current.version >= version ? undefined :
        { game, playerIds, members, names, status, ready, gameState, version, deadlineMs, reward: reward ?? null });
});
