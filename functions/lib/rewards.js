"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.verifiedResult = verifiedResult;
exports.settleReward = settleReward;
const progression_js_1 = require("./progression.js");
const referrals_js_1 = require("./referrals.js");
const firestore_1 = require("firebase-admin/firestore");
const leaderboard_js_1 = require("./leaderboard.js");
const https_1 = require("firebase-functions/v2/https");
const games_js_1 = require("./games.js");
function verifiedResult(match, uid, moves, layouts) {
    const players = match.get('playerIds');
    if (!players?.includes(uid))
        throw new https_1.HttpsError('permission-denied', 'Match unavailable');
    if (match.get('protocolVersion') !== 1 || match.get('mode') !== 'random' ||
        !['active', 'won', 'draw'].includes(match.get('status'))) {
        throw new https_1.HttpsError('failed-precondition', 'Match is not eligible for finalization');
    }
    const state = (0, games_js_1.replay)(match.get('game'), players, moves, layouts);
    if (!state.ended)
        throw new https_1.HttpsError('failed-precondition', 'Match is incomplete');
    return state;
}
async function settleReward(tx, match, uid, moves, layouts, completedAt = Date.now()) {
    const state = verifiedResult(match, uid, moves, layouts);
    const winner = state.winnerUid;
    const previous = match.get('reward');
    if (previous)
        return previous;
    const reward = { winnerUid: winner, amount: winner === null ? 0 : 10 };
    const applyReferrals = await (0, referrals_js_1.planReferralProgress)(tx, match.ref.firestore, match.get('playerIds'), completedAt);
    if (winner !== null) {
        const wallet = match.ref.firestore.doc(`users/${winner}`);
        const ledger = wallet.collection('coinTransactions').doc(`online-${match.id}`);
        const profile = await tx.get(wallet);
        if (!profile.exists)
            throw new https_1.HttpsError('failed-precondition', 'Winner wallet unavailable');
        await (0, leaderboard_js_1.recordLeaderboardWin)(tx, match.ref.firestore, match.get('playerIds'), winner, profile, completedAt);
        (0, progression_js_1.recordMissionEvent)(tx, wallet, completedAt, match.get("game"));
        tx.create(ledger, {
            type: 'online_win', amount: reward.amount, matchId: match.id,
            gameId: match.get('game') === 'ticTacToe' ? 'tic_tac_toe' : match.get('game'),
            createdAt: firestore_1.FieldValue.serverTimestamp(),
        });
        tx.update(wallet, { coins: firestore_1.FieldValue.increment(reward.amount), verifiedOnlineWins: firestore_1.FieldValue.increment(1) });
    }
    applyReferrals();
    tx.update(match.ref, { reward, finalizedAt: firestore_1.FieldValue.serverTimestamp() });
    return reward;
}
