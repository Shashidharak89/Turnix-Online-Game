import {randomBytes} from 'node:crypto';
import {getAuth} from 'firebase-admin/auth';
import {FieldValue, getFirestore, type Firestore, type Transaction} from 'firebase-admin/firestore';
import {callableOptions, guardedCaller, verifiedCaller} from './security.js';
import {onCall, HttpsError} from 'firebase-functions/v2/https';
import {leaderboardPeriods} from './leaderboard.js';

const options = callableOptions;
const day = 86_400_000;
export async function referralCode(db: Firestore, uid: string, generate = () => randomBytes(6).toString('hex').toUpperCase()) {
  const account = db.doc(`referralAccounts/${uid}`);
  for (let attempt = 0; attempt < 5; attempt++) {
    const code = generate();
    const result = await db.runTransaction(async tx => {
      const record = await tx.get(account);
      if (record.exists) return record.get('code') as string;
      const key = db.doc(`referralCodes/${code}`);
      if ((await tx.get(key)).exists) return null;
      tx.create(key, {uid});
      tx.create(account, {code, createdAt: FieldValue.serverTimestamp()});
      return code;
    });
    if (result) return result;
  }
  throw new HttpsError('resource-exhausted', 'Try generating a code again');
}

export const getReferralCode = onCall(options, async req => {
  const uid = await guardedCaller(req,'referrals');
  return {code: await referralCode(getFirestore(), uid)};
});

export async function attribute(db: Firestore, uid: string, code: string, createdAt: number, now: number) {
  if (!/^[A-Z0-9]{8,12}$/.test(code)) throw new HttpsError('invalid-argument', 'Invalid referral code');
  const outcome = await db.runTransaction(async tx => {
    const referral = db.doc(`referrals/${uid}`);
    const existing = await tx.get(referral);
    if (existing.exists && existing.get('code') === code) return 'attached';
    if (existing.exists || !Number.isFinite(createdAt) || createdAt > now || now - createdAt >= day) {
      if (existing.exists) tx.set(db.doc(`referralReview/${uid}`), {duplicateAttempts: FieldValue.increment(1)}, {merge:true});
      return 'ineligible';
    }
    const key = await tx.get(db.doc(`referralCodes/${code}`));
    if (!key.exists) return 'invalid';
    const referrerUid = key.get('uid');
    if (referrerUid === uid) {
      tx.set(db.doc(`referralReview/${uid}`), {selfAttempts: FieldValue.increment(1)}, {merge:true});
      return 'self';
    }
    tx.create(referral, {referredUid: uid, referrerUid, code, status: 'pending', progress: 0,
      opponents: [], createdAt: FieldValue.serverTimestamp()});
    tx.set(db.doc(`referralStats/${referrerUid}`), {
      total: FieldValue.increment(1), pending: FieldValue.increment(1),
    }, {merge:true});
    return 'attached';
  });
  if (outcome === 'invalid') throw new HttpsError('not-found', 'Referral code not found');
  if (outcome !== 'attached') throw new HttpsError('failed-precondition',
    outcome === 'self' ? 'You cannot refer yourself' : 'Referral attribution is closed');
  return {attached:true};
}

export const attachReferral = onCall(options, async req => {
  const uid = await guardedCaller(req,'referrals');
  const record = await getAuth().getUser(uid);
  const code = typeof req.data?.code === 'string' ? req.data.code.trim().toUpperCase() : '';
  return attribute(getFirestore(), uid, code, Date.parse(record.metadata.creationTime), Date.now());
});

/** Read before any settlement writes, then apply the planned updates in the same transaction. */
export async function planReferralProgress(tx: Transaction, db: Firestore, players: readonly string[], now: number) {
  const records = await tx.getAll(...players.map(uid => db.doc(`referrals/${uid}`)));
  const progress = records.flatMap((record, side) => {
    const data = record.data();
    const opponent = players[1 - side];
    if (!data || !['pending', 'in_progress'].includes(data.status) ||
        opponent === data.referrerUid || data.opponents?.includes(opponent) ||
        (data.createdAt?.toMillis() ?? Infinity) > now) return [];
    return [{record, data, opponents: [...(data.opponents ?? []), opponent]}];
  });
  let pairFlag = false;
  if (progress.length) {
    const [first, second] = [...players].sort();
    const pair = await tx.get(db.doc(`leaderboardPairReview/${leaderboardPeriods(now).today}/${first}/${second}`));
    pairFlag = pair.get('review') === true || (pair.get('completedWins') ?? 0) >= 4;
  }
  return () => {
    for (const {record, data, opponents} of progress) {
      const qualified = opponents.length >= 3;
      const rapid = qualified && now - data.createdAt.toMillis() < 10 * 60_000;
      const flagged = pairFlag || data.reviewRequired === true || rapid;
      tx.update(record.ref, {opponents, progress: opponents.length, reviewRequired: flagged,
        status: qualified ? (flagged ? 'under_review' : 'qualified') : 'in_progress'});
      if (qualified) tx.set(db.doc(`referralStats/${data.referrerUid}`), {
        pending: FieldValue.increment(-1), qualified: FieldValue.increment(1),
      }, {merge:true});
    }
  };
}

export function requireReferralAdmin(allowed: unknown) {
  if (allowed !== true) throw new HttpsError('permission-denied', 'Administrator required');
}

export async function reviewReferral(db: Firestore, admin: string, id: string, action: string) {
  if (!/^[^/]{1,128}$/.test(id) || !['approve','reject','credit'].includes(action)) {
    throw new HttpsError('invalid-argument', 'Invalid review action');
  }
  return db.runTransaction(async tx => {
    const doc = await tx.get(db.doc(`referrals/${id}`));
    if (!doc.exists) throw new HttpsError('not-found', 'Referral does not exist');
    const data = doc.data()!;
    if (admin === data.referrerUid || admin === data.referredUid) {
      throw new HttpsError('permission-denied', 'An independent administrator must review');
    }
    if (action === 'credit') {
      if (data.status === 'rewarded') return {status:'rewarded'};
      if (data.status !== 'approved') throw new HttpsError('failed-precondition', 'Approval required');
      const config = await tx.get(db.doc('referralConfig/rewards'));
      if (process.env.TURNIX_ENABLE_REFERRAL_CREDIT !== 'true' || config.get('manualPayoutsEnabled') !== true) throw new HttpsError('failed-precondition', 'Referral payouts are disabled');
      const coins = config.get('amount') ?? 50;
      if (!Number.isSafeInteger(coins) || coins < 1 || coins > 1000) throw new HttpsError('failed-precondition','Invalid reward configuration');
      const wallet = db.doc(`users/${data.referrerUid}`);
      tx.create(wallet.collection('coinTransactions').doc(`referral-${id}`), {
        type:'referral_reward', referralId:id, amount:coins, createdAt:FieldValue.serverTimestamp(),
      });
      tx.update(wallet, {coins:FieldValue.increment(coins)});
      tx.update(doc.ref, {status:'rewarded', rewardedAmount:coins, creditedBy:admin, creditedAt:FieldValue.serverTimestamp()});
      tx.set(db.doc(`referralStats/${data.referrerUid}`), {coins:FieldValue.increment(coins)}, {merge:true});
      return {status:'rewarded'};
    }
    const status = action === 'approve' ? 'approved' : 'rejected';
    if (data.status === status) return {status};
    if (!['qualified','under_review'].includes(data.status)) throw new HttpsError('failed-precondition','Referral is not ready for review');
    tx.update(doc.ref, {status, reviewedBy:admin, reviewedAt:FieldValue.serverTimestamp()});
    if (status === 'rejected') tx.set(db.doc(`referralStats/${data.referrerUid}`), {qualified:FieldValue.increment(-1)}, {merge:true});
    return {status};
  });
}

export const administerReferral = onCall(options, async req => {
  const admin = verifiedCaller(req);
  requireReferralAdmin(req.auth?.token.referralAdmin);
  const account = await getAuth().getUser(admin);
  requireReferralAdmin(!account.disabled && account.customClaims?.referralAdmin === true);
  await guardedCaller(req,'referrals');
  return reviewReferral(getFirestore(), admin, String(req.data?.id ?? ''), String(req.data?.action ?? ''));
});

export const getReferralHistory = onCall(options, async req => {
  const uid = await guardedCaller(req,'referrals');
  const db = getFirestore();
  const cursor = req.data?.after;
  if (cursor != null && (typeof cursor !== 'string' || !/^[^/]{1,128}$/.test(cursor))) {
    throw new HttpsError('invalid-argument', 'Invalid history cursor');
  }
  const ordered = db.collection('referrals').where('referrerUid', '==', uid)
    .orderBy('createdAt', 'desc');
  let query: FirebaseFirestore.Query = ordered;
  if (cursor) {
    const previous = await db.doc(`referrals/${cursor}`).get();
    if (previous.get('referrerUid') !== uid) throw new HttpsError('permission-denied', 'Invalid history cursor');
    query = ordered.startAfter(previous);
  }
  const [entries, stats, config] = await Promise.all([
    query.limit(21).get(), db.doc(`referralStats/${uid}`).get(), db.doc('referralConfig/rewards').get(),
  ]);
  const rows = entries.docs.slice(0,20).map(doc => ({
    id: doc.id, status: doc.get('status'), progress: doc.get('progress') ?? 0,
    joinedAt: doc.get('createdAt')?.toMillis() ?? 0,
  }));
  return {rows, next: entries.size > 20 ? rows.at(-1)?.id : null,
    total: stats.get('total') ?? 0, qualified: stats.get('qualified') ?? 0,
    pending: stats.get('pending') ?? 0, coins: stats.get('coins') ?? 0, amount: config.get('amount') ?? 50};
});
