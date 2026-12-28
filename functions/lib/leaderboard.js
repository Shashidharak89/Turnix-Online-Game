"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.leaderboardPeriods = leaderboardPeriods;
exports.recordLeaderboardWin = recordLeaderboardWin;
const firestore_1 = require("firebase-admin/firestore");
const dayMs = 86_400_000;
const istOffsetMs = 330 * 60_000;
const dateKey = (date) => date.toISOString().slice(0, 10);
function leaderboardPeriods(epochMs) {
    const date = new Date(epochMs + istOffsetMs);
    const midnight = Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate());
    const monday = new Date(midnight - ((date.getUTCDay() + 6) % 7) * dayMs);
    return {
        today: `day-${dateKey(date)}`,
        week: `week-${dateKey(monday)}`,
        quarter: `quarter-${date.getUTCFullYear()}-Q${Math.floor(date.getUTCMonth() / 3) + 1}`,
        all: 'all',
    };
}
async function recordLeaderboardWin(tx, db, players, winner, profile, completedAt) {
    const periods = leaderboardPeriods(completedAt);
    // Auth UIDs cannot contain slashes here because they already identify Firestore documents.
    const pair = db.collection('leaderboardPairReview').doc(periods.today)
        .collection(players.slice().sort()[0]).doc(players.slice().sort()[1]);
    const previous = await tx.get(pair);
    const completedWins = (previous.get('completedWins') ?? 0) + 1;
    tx.set(pair, { completedWins, review: completedWins >= 5, updatedAt: firestore_1.FieldValue.serverTimestamp() });
    const sourceName = profile.get('displayName');
    const sourcePhoto = profile.get('photoUrl');
    const name = typeof sourceName === 'string' ? sourceName.trim().slice(0, 80) : '';
    let photoUrl = '';
    if (typeof sourcePhoto === 'string' && sourcePhoto.length <= 2048) {
        try {
            const url = new URL(sourcePhoto);
            if (url.protocol === 'https:' && url.hostname.endsWith('.googleusercontent.com') &&
                !url.username && !url.password && !url.port)
                photoUrl = url.href;
        }
        catch { /* An invalid photo uses the app's initials avatar. */ }
    }
    for (const period of Object.values(periods)) {
        tx.set(db.doc(`leaderboards/${period}/players/${winner}`), {
            uid: winner, displayName: name || 'Player', photoUrl, wins: firestore_1.FieldValue.increment(1),
        }, { merge: true });
    }
}
