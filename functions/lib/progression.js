"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.claimMissionReward = exports.refreshSeasonArchive = exports.rankFor = exports.thresholds = exports.ranks = void 0;
exports.seasonFor = seasonFor;
exports.missionWindow = missionWindow;
exports.recordMissionEvent = recordMissionEvent;
exports.missionList = missionList;
exports.archiveSeasons = archiveSeasons;
exports.claimMissionXp = claimMissionXp;
const firestore_1 = require("firebase-admin/firestore");
const https_1 = require("firebase-functions/v2/https");
const calendar_js_1 = require("./calendar.js");
const scopes = ['d', 'w', 'm'];
const dayMs = 86_400_000;
const epochDay = (year, month, day = 1) => Date.UTC(year, month, day) / dayMs;
function seasonFor(day) {
    const date = new Date(day * dayMs);
    return `${date.getUTCFullYear()}-Q${Math.floor(date.getUTCMonth() / 3) + 1}`;
}
function missionWindow(scope, day) {
    const date = new Date(day * dayMs);
    const year = date.getUTCFullYear();
    const monday = day - (date.getUTCDay() + 6) % 7;
    const start = scope === 'd' ? day : scope === 'w' ? monday : epochDay(year, date.getUTCMonth());
    const end = scope === 'd' ? day + 1 : scope === 'w' ? monday + 7 : epochDay(year, date.getUTCMonth() + 1);
    return { id: `${scope}-${start}`, start, end };
}
function legacySplitWeek(day, start) {
    const date = new Date(day * dayMs);
    const quarterStart = epochDay(date.getUTCFullYear(), Math.floor(date.getUTCMonth() / 3) * 3);
    return quarterStart > start ? `w-${quarterStart}` : null;
}
function combineProgress(main = {}, legacy) {
    if (!legacy)
        return main;
    return { ...main, days: (main.days ?? 0) + (legacy.days ?? 0),
        wins: games.map((_, i) => (main.wins?.[i] ?? 0) + (legacy.wins?.[i] ?? 0)) };
}
exports.ranks = ['Bronze', 'Silver', 'Gold', 'Platinum', 'Diamond', 'Legend'];
exports.thresholds = [0, 500, 1500, 3000, 5000, 10000];
const rankFor = (xp) => exports.ranks[exports.thresholds.reduce((rank, threshold, index) => xp >= threshold ? index : rank, 0)];
exports.rankFor = rankFor;
const games = ['tic_tac_toe', 'connect_four', 'hero_duel', 'number_duel', 'dots_and_boxes', 'mini_battleship'];
function recordMissionEvent(tx, user, now, game) {
    // The enclosing ledger transaction creates the unique event and calls this only once.
    const gameIndex = game ? games.indexOf(game === 'ticTacToe' ? 'tic_tac_toe' : game) : -1;
    if (game && gameIndex < 0)
        throw new Error('Unknown mission game');
    for (const scope of scopes) {
        const window = missionWindow(scope, (0, calendar_js_1.checkInDay)(now));
        const counter = game ? `game${gameIndex}` : 'days';
        tx.set(user.collection('missionProgress').doc(window.id), {
            scope, [counter]: firestore_1.FieldValue.increment(1),
        }, { merge: true });
    }
}
function missionList(scope, length, progress = {}) {
    const wins = games.map((_, i) => (progress.wins?.[i] ?? 0) + (progress[`game${i}`] ?? 0));
    const total = wins.reduce((a, b) => a + b, 0);
    const distinct = wins.filter(count => count > 0).length;
    const days = progress.days ?? 0;
    const values = scope === 'd' ? [
        ['Check in today', days, 1, 20], ['Win 3 online battles', total, 3, 60], ['Win 1 Connect Four battle', wins[1], 1, 30],
    ] : scope === 'w' ? [
        ['Win 10 online battles', total, 10, 180], ['Check in on 5 days', days, 5, 120], ['Win in 3 distinct games', distinct, 3, 150],
    ] : [
        ['Win 30 online battles', total, 30, 500], ['Check in on 20 days', days, 20, 400], ['Win in 5 distinct games', distinct, 5, 300],
    ];
    return values.map(([name, count, target, xp], index) => ({ name, count, target, xp, index }))
        .filter(mission => !(scope === 'w' && mission.index === 1 && length < mission.target));
}
async function planArchive(tx, user, season, claiming = false) {
    const meta = user.collection('progression').doc('archive');
    const checkpoint = await tx.get(meta);
    const through = checkpoint.get('before');
    if (claiming && through && through > season)
        throw new https_1.HttpsError('failed-precondition', 'Season has ended');
    if (through && through >= season)
        return () => { };
    let query = user.collection('seasons').where(firestore_1.FieldPath.documentId(), '<', season);
    if (through)
        query = query.where(firestore_1.FieldPath.documentId(), '>=', through);
    const history = await tx.get(query);
    return () => {
        for (const record of history.docs) {
            const xp = record.get('xp');
            if (/^\d{4}-Q[1-4]$/.test(record.id) && Number.isSafeInteger(xp) && xp > 0 && !record.get('archivedAt')) {
                tx.update(record.ref, { rank: (0, exports.rankFor)(xp), medal: (0, exports.rankFor)(xp), archivedAt: firestore_1.FieldValue.serverTimestamp() });
            }
        }
        tx.set(meta, { before: season });
    };
}
async function archiveSeasons(db, uid, now) {
    await db.runTransaction(async (tx) => {
        const archive = await planArchive(tx, db.doc(`users/${uid}`), seasonFor((0, calendar_js_1.checkInDay)(now)));
        archive();
    });
}
async function claimMissionXp(db, uid, scope, windowId, index, now) {
    if (!scopes.includes(scope) || !Number.isInteger(index) || index < 0 || index > 2 ||
        !new RegExp(`^${scope}-[0-9]+$`).test(windowId)) {
        throw new https_1.HttpsError('invalid-argument', 'Invalid mission');
    }
    const day = (0, calendar_js_1.checkInDay)(now);
    const window = missionWindow(scope, day);
    const season = seasonFor(day);
    const user = db.doc(`users/${uid}`);
    const id = `${windowId}-${index}`;
    return db.runTransaction(async (tx) => {
        const claim = user.collection('missionClaims').doc(id);
        const recorded = await tx.get(claim);
        if (recorded.exists)
            return { awarded: false, xp: recorded.get('xp') };
        if (window.id !== windowId)
            throw new https_1.HttpsError('failed-precondition', 'Mission period ended');
        const current = user.collection('seasons').doc(season);
        const [progress, xpRecord] = await tx.getAll(user.collection('missionProgress').doc(window.id), current);
        const legacyId = scope === 'w' ? legacySplitWeek(day, window.start) : null;
        let legacy;
        if (legacyId) {
            const [legacyClaim, legacyProgress] = await tx.getAll(user.collection('missionClaims').doc(`${legacyId}-${index}`), user.collection('missionProgress').doc(legacyId));
            if (legacyClaim.exists)
                return { awarded: false, xp: legacyClaim.get('xp') };
            legacy = legacyProgress.data();
        }
        const mission = missionList(scope, window.end - window.start, combineProgress(progress.data(), legacy))
            .find(item => item.index === index);
        if (!mission || mission.count < mission.target)
            throw new https_1.HttpsError('failed-precondition', 'Mission is not complete');
        const archive = await planArchive(tx, user, season, true);
        const before = xpRecord.get('xp') ?? 0;
        const after = before + mission.xp;
        archive();
        tx.create(claim, { scope, n: index, season, xp: mission.xp, createdAt: firestore_1.FieldValue.serverTimestamp() });
        tx.set(current, { xp: after, lastClaim: id }, { merge: true });
        return { awarded: true, xp: mission.xp, seasonalXp: after, season, rankUp: (0, exports.rankFor)(before) !== (0, exports.rankFor)(after), claimId: id };
    });
}
function authenticated(req) {
    if (!req.auth || !req.app || req.auth.token.firebase?.sign_in_provider !== 'google.com') {
        throw new https_1.HttpsError('unauthenticated', 'Verified Google sign-in required');
    }
    return req.auth.uid;
}
const callable = { enforceAppCheck: true, region: 'us-central1', minInstances: 0, maxInstances: 5 };
exports.refreshSeasonArchive = (0, https_1.onCall)(callable, async (req) => {
    await archiveSeasons((0, firestore_1.getFirestore)(), authenticated(req), Date.now());
    return { ready: true };
});
exports.claimMissionReward = (0, https_1.onCall)(callable, req => claimMissionXp((0, firestore_1.getFirestore)(), authenticated(req), req.data?.scope, req.data?.windowId ?? '', req.data?.index, Date.now()));
