"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.callableOptions = void 0;
exports.verifiedCaller = verifiedCaller;
exports.enforceRequestLimit = enforceRequestLimit;
exports.guardedCaller = guardedCaller;
const firestore_1 = require("firebase-admin/firestore");
const https_1 = require("firebase-functions/v2/https");
function verifiedCaller(req) {
    if (!req.auth)
        throw new https_1.HttpsError('unauthenticated', 'Firebase sign-in required');
    if (req.auth.token.firebase?.sign_in_provider !== 'google.com')
        throw new https_1.HttpsError('permission-denied', 'Google sign-in required');
    // enforceAppCheck rejects requests before callable execution in production. Keep this
    // handler check explicit so emulator and non-enforced environments never conflate it
    // with Firebase Authentication failure.
    if (!req.app)
        throw new https_1.HttpsError('failed-precondition', 'Firebase App Check verification required');
    return req.auth.uid;
}
exports.callableOptions = { enforceAppCheck: true, region: 'asia-southeast1',
    minInstances: 0, maxInstances: 5, memory: '256MiB', timeoutSeconds: 30 };
const defaults = { matchmaking: 12, gameplay: 90, economy: 24, referrals: 20, social: 30 };
async function enforceRequestLimit(uid, group, now = Date.now()) {
    const configured = Number(process.env[`TURNIX_LIMIT_${group.toUpperCase()}`]);
    const limit = Number.isSafeInteger(configured) && configured > 0 && configured <= 300
        ? configured : defaults[group];
    const window = Math.floor(now / 60_000);
    const db = (0, firestore_1.getFirestore)();
    const ref = db.collection('requestLimits').doc(uid).collection('windows').doc(`${group}-${window}`);
    await db.runTransaction(async (tx) => {
        const count = (await tx.get(ref)).get('count') ?? 0;
        if (count >= limit)
            throw new https_1.HttpsError('resource-exhausted', 'Too many requests. Try again shortly.');
        tx.set(ref, { count: count + 1, expiresAt: firestore_1.Timestamp.fromMillis((window + 3) * 60_000) });
    });
}
async function guardedCaller(req, group) {
    const uid = verifiedCaller(req);
    await enforceRequestLimit(uid, group);
    return uid;
}
