"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.getReferralHistory = exports.administerReferral = exports.attachReferral = exports.getReferralCode = void 0;
exports.referralCode = referralCode;
exports.attribute = attribute;
exports.planReferralProgress = planReferralProgress;
exports.requireReferralAdmin = requireReferralAdmin;
exports.reviewReferral = reviewReferral;
const node_crypto_1 = require("node:crypto");
const auth_1 = require("firebase-admin/auth");
const firestore_1 = require("firebase-admin/firestore");
const security_js_1 = require("./security.js");
const https_1 = require("firebase-functions/v2/https");
const leaderboard_js_1 = require("./leaderboard.js");
const options = security_js_1.callableOptions;
const day = 86_400_000;
async function referralCode(db, uid, generate = () => (0, node_crypto_1.randomBytes)(6).toString('hex').toUpperCase()) {
    const account = db.doc(`referralAccounts/${uid}`);
    for (let attempt = 0; attempt < 5; attempt++) {
        const code = generate();
        const result = await db.runTransaction(async (tx) => {
            const record = await tx.get(account);
            if (record.exists)
                return record.get('code');
            const key = db.doc(`referralCodes/${code}`);
            if ((await tx.get(key)).exists)
                return null;
            tx.create(key, { uid });
            tx.create(account, { code, createdAt: firestore_1.FieldValue.serverTimestamp() });
            return code;
        });
        if (result)
            return result;
    }
    throw new https_1.HttpsError('resource-exhausted', 'Try generating a code again');
}
exports.getReferralCode = (0, https_1.onCall)(options, async (req) => {
    const uid = await (0, security_js_1.guardedCaller)(req, 'referrals');
    return { code: await referralCode((0, firestore_1.getFirestore)(), uid) };
});
async function attribute(db, uid, code, createdAt, now) {
    if (!/^[A-Z0-9]{8,12}$/.test(code))
        throw new https_1.HttpsError('invalid-argument', 'Invalid referral code');
    const outcome = await db.runTransaction(async (tx) => {
        const referral = db.doc(`referrals/${uid}`);
        const existing = await tx.get(referral);
        if (existing.exists && existing.get('code') === code)
            return 'attached';
        if (existing.exists || !Number.isFinite(createdAt) || createdAt > now || now - createdAt >= day) {
            if (existing.exists)
                tx.set(db.doc(`referralReview/${uid}`), { duplicateAttempts: firestore_1.FieldValue.increment(1) }, { merge: true });
            return 'ineligible';
        }
        const key = await tx.get(db.doc(`referralCodes/${code}`));
        if (!key.exists)
            return 'invalid';
        const referrerUid = key.get('uid');
        if (referrerUid === uid) {
            tx.set(db.doc(`referralReview/${uid}`), { selfAttempts: firestore_1.FieldValue.increment(1) }, { merge: true });
            return 'self';
        }
        tx.create(referral, { referredUid: uid, referrerUid, code, status: 'pending', progress: 0,
            opponents: [], createdAt: firestore_1.FieldValue.serverTimestamp() });
        tx.set(db.doc(`referralStats/${referrerUid}`), {
            total: firestore_1.FieldValue.increment(1), pending: firestore_1.FieldValue.increment(1),
        }, { merge: true });
        return 'attached';
    });
    if (outcome === 'invalid')
        throw new https_1.HttpsError('not-found', 'Referral code not found');
    if (outcome !== 'attached')
        throw new https_1.HttpsError('failed-precondition', outcome === 'self' ? 'You cannot refer yourself' : 'Referral attribution is closed');
    return { attached: true };
}
exports.attachReferral = (0, https_1.onCall)(options, async (req) => {
    const uid = await (0, security_js_1.guardedCaller)(req, 'referrals');
    const record = await (0, auth_1.getAuth)().getUser(uid);
    const code = typeof req.data?.code === 'string' ? req.data.code.trim().toUpperCase() : '';
    return attribute((0, firestore_1.getFirestore)(), uid, code, Date.parse(record.metadata.creationTime), Date.now());
});
/** Read before any settlement writes, then apply the planned updates in the same transaction. */
async function planReferralProgress(tx, db, players, now) {
    const records = await tx.getAll(...players.map(uid => db.doc(`referrals/${uid}`)));
    const progress = records.flatMap((record, side) => {
        const data = record.data();
        const opponent = players[1 - side];
        if (!data || !['pending', 'in_progress'].includes(data.status) ||
            opponent === data.referrerUid || data.opponents?.includes(opponent) ||
            (data.createdAt?.toMillis() ?? Infinity) > now)
            return [];
        return [{ record, data, opponents: [...(data.opponents ?? []), opponent] }];
    });
    let pairFlag = false;
    if (progress.length) {
        const [first, second] = [...players].sort();
        const pair = await tx.get(db.doc(`leaderboardPairReview/${(0, leaderboard_js_1.leaderboardPeriods)(now).today}/${first}/${second}`));
        pairFlag = pair.get('review') === true || (pair.get('completedWins') ?? 0) >= 4;
    }
    return () => {
        for (const { record, data, opponents } of progress) {
            const qualified = opponents.length >= 3;
            const rapid = qualified && now - data.createdAt.toMillis() < 10 * 60_000;
            const flagged = pairFlag || data.reviewRequired === true || rapid;
            tx.update(record.ref, { opponents, progress: opponents.length, reviewRequired: flagged,
                status: qualified ? (flagged ? 'under_review' : 'qualified') : 'in_progress' });
            if (qualified)
                tx.set(db.doc(`referralStats/${data.referrerUid}`), {
                    pending: firestore_1.FieldValue.increment(-1), qualified: firestore_1.FieldValue.increment(1),
                }, { merge: true });
        }
    };
}
function requireReferralAdmin(allowed) {
    if (allowed !== true)
        throw new https_1.HttpsError('permission-denied', 'Administrator required');
}
async function reviewReferral(db, admin, id, action) {
    if (!/^[^/]{1,128}$/.test(id) || !['approve', 'reject', 'credit'].includes(action)) {
        throw new https_1.HttpsError('invalid-argument', 'Invalid review action');
    }
    return db.runTransaction(async (tx) => {
        const doc = await tx.get(db.doc(`referrals/${id}`));
        if (!doc.exists)
            throw new https_1.HttpsError('not-found', 'Referral does not exist');
        const data = doc.data();
        if (admin === data.referrerUid || admin === data.referredUid) {
            throw new https_1.HttpsError('permission-denied', 'An independent administrator must review');
        }
        if (action === 'credit') {
            if (data.status === 'rewarded')
                return { status: 'rewarded' };
            if (data.status !== 'approved')
                throw new https_1.HttpsError('failed-precondition', 'Approval required');
            const config = await tx.get(db.doc('referralConfig/rewards'));
            if (process.env.TURNIX_ENABLE_REFERRAL_CREDIT !== 'true' || config.get('manualPayoutsEnabled') !== true)
                throw new https_1.HttpsError('failed-precondition', 'Referral payouts are disabled');
            const coins = config.get('amount') ?? 50;
            if (!Number.isSafeInteger(coins) || coins < 1 || coins > 1000)
                throw new https_1.HttpsError('failed-precondition', 'Invalid reward configuration');
            const wallet = db.doc(`users/${data.referrerUid}`);
            tx.create(wallet.collection('coinTransactions').doc(`referral-${id}`), {
                type: 'referral_reward', referralId: id, amount: coins, createdAt: firestore_1.FieldValue.serverTimestamp(),
            });
            tx.update(wallet, { coins: firestore_1.FieldValue.increment(coins) });
            tx.update(doc.ref, { status: 'rewarded', rewardedAmount: coins, creditedBy: admin, creditedAt: firestore_1.FieldValue.serverTimestamp() });
            tx.set(db.doc(`referralStats/${data.referrerUid}`), { coins: firestore_1.FieldValue.increment(coins) }, { merge: true });
            return { status: 'rewarded' };
        }
        const status = action === 'approve' ? 'approved' : 'rejected';
        if (data.status === status)
            return { status };
        if (!['qualified', 'under_review'].includes(data.status))
            throw new https_1.HttpsError('failed-precondition', 'Referral is not ready for review');
        tx.update(doc.ref, { status, reviewedBy: admin, reviewedAt: firestore_1.FieldValue.serverTimestamp() });
        if (status === 'rejected')
            tx.set(db.doc(`referralStats/${data.referrerUid}`), { qualified: firestore_1.FieldValue.increment(-1) }, { merge: true });
        return { status };
    });
}
exports.administerReferral = (0, https_1.onCall)(options, async (req) => {
    const admin = (0, security_js_1.verifiedCaller)(req);
    requireReferralAdmin(req.auth?.token.referralAdmin);
    const account = await (0, auth_1.getAuth)().getUser(admin);
    requireReferralAdmin(!account.disabled && account.customClaims?.referralAdmin === true);
    await (0, security_js_1.guardedCaller)(req, 'referrals');
    return reviewReferral((0, firestore_1.getFirestore)(), admin, String(req.data?.id ?? ''), String(req.data?.action ?? ''));
});
exports.getReferralHistory = (0, https_1.onCall)(options, async (req) => {
    const uid = await (0, security_js_1.guardedCaller)(req, 'referrals');
    const db = (0, firestore_1.getFirestore)();
    const cursor = req.data?.after;
    if (cursor != null && (typeof cursor !== 'string' || !/^[^/]{1,128}$/.test(cursor))) {
        throw new https_1.HttpsError('invalid-argument', 'Invalid history cursor');
    }
    const ordered = db.collection('referrals').where('referrerUid', '==', uid)
        .orderBy('createdAt', 'desc');
    let query = ordered;
    if (cursor) {
        const previous = await db.doc(`referrals/${cursor}`).get();
        if (previous.get('referrerUid') !== uid)
            throw new https_1.HttpsError('permission-denied', 'Invalid history cursor');
        query = ordered.startAfter(previous);
    }
    const [entries, stats, config] = await Promise.all([
        query.limit(21).get(), db.doc(`referralStats/${uid}`).get(), db.doc('referralConfig/rewards').get(),
    ]);
    const rows = entries.docs.slice(0, 20).map(doc => ({
        id: doc.id, status: doc.get('status'), progress: doc.get('progress') ?? 0,
        joinedAt: doc.get('createdAt')?.toMillis() ?? 0,
    }));
    return { rows, next: entries.size > 20 ? rows.at(-1)?.id : null,
        total: stats.get('total') ?? 0, qualified: stats.get('qualified') ?? 0,
        pending: stats.get('pending') ?? 0, coins: stats.get('coins') ?? 0, amount: config.get('amount') ?? 50 };
});
