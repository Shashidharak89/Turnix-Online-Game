"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.onOnlineMatchFinalized = exports.attachReferral = exports.getLeaderboard = void 0;
const app_1 = require("firebase-admin/app");
const firestore_1 = require("firebase-admin/firestore");
const https_1 = require("firebase-functions/v2/https");
const v2_1 = require("firebase-functions/v2");
const firebase_functions_1 = require("firebase-functions");
(0, app_1.initializeApp)();
(0, v2_1.setGlobalOptions)({ region: 'us-central1', maxInstances: 5, memory: '256MiB', timeoutSeconds: 30 });
const db = (0, firestore_1.getFirestore)();
const requireUser = (uid, app) => { if (!uid)
    throw new https_1.HttpsError('unauthenticated', 'Sign in required'); if (!app)
    throw new https_1.HttpsError('failed-precondition', 'App Check required'); return uid; };
const rate = async (uid, key, limit = 12) => { const ref = db.doc(`rateLimits/${uid}_${key}`); await db.runTransaction(async (tx) => { const s = await tx.get(ref); const now = Date.now(); const d = s.data(); if (d && now - d.startedAt < 60000 && d.count >= limit)
    throw new https_1.HttpsError('resource-exhausted', 'Try again later'); tx.set(ref, { startedAt: d && now - d.startedAt < 60000 ? d.startedAt : now, count: d && now - d.startedAt < 60000 ? d.count + 1 : 1 }); }); };
exports.getLeaderboard = (0, https_1.onCall)({ enforceAppCheck: true }, async (req) => { const uid = requireUser(req.auth?.uid, req.app); const period = String(req.data?.period ?? 'today'); if (!['today', 'week', 'quarter', 'all'].includes(period))
    throw new https_1.HttpsError('invalid-argument', 'Invalid period'); await rate(uid, 'leaderboard', 30); const snap = await db.collection('leaderboards').doc(period).collection('players').orderBy('wins', 'desc').orderBy('uid').limit(50).get(); const rows = snap.docs.map(d => ({ uid: d.id, wins: d.get('wins') ?? 0, name: d.get('displayName') ?? 'Turnix player', photoUrl: d.get('photoUrl') ?? null })); return { rows, hasMore: snap.size === 50 }; });
exports.attachReferral = (0, https_1.onCall)({ enforceAppCheck: true }, async (req) => { const uid = requireUser(req.auth?.uid, req.app); const code = String(req.data?.code ?? '').trim().toUpperCase(); if (!/^[A-Z0-9]{8}$/.test(code))
    throw new https_1.HttpsError('invalid-argument', 'Invalid referral code'); await rate(uid, 'referral', 5); const codeSnap = await db.doc(`referralCodes/${code}`).get(); if (!codeSnap.exists)
    throw new https_1.HttpsError('not-found', 'Referral code not found'); const referrer = codeSnap.get('uid'); if (referrer === uid)
    throw new https_1.HttpsError('failed-precondition', 'You cannot refer yourself'); await db.runTransaction(async (tx) => { const ref = db.doc(`referrals/${uid}`); const old = await tx.get(ref); if (old.exists)
    throw new https_1.HttpsError('already-exists', 'Referral attribution is already set'); tx.create(ref, { referredUid: uid, referrerUid: referrer, status: 'pending', qualifyingWins: 0, createdAt: firestore_1.FieldValue.serverTimestamp() }); }); return { attached: true }; });
exports.onOnlineMatchFinalized = (0, https_1.onCall)({ enforceAppCheck: true }, async (req) => { const uid = requireUser(req.auth?.uid, req.app); const matchId = String(req.data?.matchId ?? ''); if (!/^[A-Za-z0-9_-]{8,128}$/.test(matchId))
    throw new https_1.HttpsError('invalid-argument', 'Invalid match id'); await rate(uid, 'finalize', 8); firebase_functions_1.logger.warn('Match finalization requires trusted move validation; reward withheld', { uid, matchId }); throw new https_1.HttpsError('failed-precondition', 'Authoritative move history is not available to the reward validator; no reward was issued.'); });
