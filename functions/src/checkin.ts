import {FieldValue, getFirestore, type Firestore} from 'firebase-admin/firestore';
import {HttpsError, onCall, type CallableRequest} from 'firebase-functions/v2/https';

import {checkInDay} from "./calendar.js";
import {recordMissionEvent} from "./progression.js";
export {checkInDay};

export function nextStreak(lastDay: number, streak: number, longest: number, today: number) {
  const current = lastDay === today ? Math.max(1, streak) : lastDay === today - 1 ? streak + 1 : 1;
  return {current, longest: Math.max(current, longest)};
}

export function cycleReward(streak: number) {
  const cycle = (streak - 1) % 7 + 1;
  return {cycle, amount: cycle === 7 ? 10 : cycle};
}

export function checkInUser(req: Pick<CallableRequest, 'auth' | 'app'>) {
  if (!req.auth || !req.app || req.auth.token.firebase.sign_in_provider !== 'google.com') {
    throw new HttpsError('unauthenticated', 'Verified Google sign-in required');
  }
  return req.auth.uid;
}

export async function processCheckIn(db: Firestore, uid: string, claim: boolean, now = Date.now()) {
  const today = checkInDay(now);
  const profile = db.doc(`users/${uid}`);
  // The user-scoped path and existing day ID preserve legacy ledger and mission compatibility.
  const ledger = profile.collection('coinTransactions').doc(`checkin-${today}`);
  return db.runTransaction(async tx => {
    const snap = await tx.get(profile);
    if (!snap.exists) throw new HttpsError('failed-precondition', 'Profile unavailable');
    const data = snap.data()!;
    const lastClaim = data.lastCheckinDay ?? -1;
    const lastLogin = data.lastEligibleLoginDay ?? lastClaim;
    // Never move a day backwards if requests at midnight arrive out of order.
    if (lastLogin > today || lastClaim > today) throw new HttpsError('aborted', 'Refresh the current day');
    const login = nextStreak(lastLogin, data.loginStreak ?? data.currentStreak ?? 0,
      data.longestLoginStreak ?? data.longestStreak ?? 0, today);
    const checkIn = nextStreak(lastClaim, data.currentStreak ?? 0, data.longestStreak ?? 0, today);
    const reward = cycleReward(checkIn.current);
    const existing = claim && lastClaim < today ? await tx.get(ledger) : null;
    const awarded = Boolean(existing && !existing.exists);
    const credited = lastClaim === today || awarded || existing?.exists === true;
    const updates: Record<string, unknown> = {};
    if (data.lastEligibleLoginDay !== today) {
      Object.assign(updates, {lastEligibleLoginDay: today, loginStreak: login.current,
        longestLoginStreak: login.longest, lastEligibleLoginAt: FieldValue.serverTimestamp()});
    }
    if (awarded) {
      recordMissionEvent(tx, profile, now);
      tx.create(ledger, {type:'daily_checkin', day:today, cycle:reward.cycle,
        amount:reward.amount, createdAt:FieldValue.serverTimestamp()});
      Object.assign(updates, {lastCheckinDay:today, lastCheckinAt:FieldValue.serverTimestamp(),
        currentStreak:checkIn.current, longestStreak:checkIn.longest, rewardCycle:reward.cycle,
        coins:FieldValue.increment(reward.amount)});
    }
    if (Object.keys(updates).length) tx.update(profile, updates);
    return {serverTime:now, today, credited, awarded, amount:reward.amount, cycle:reward.cycle,
      day:credited ? today : lastClaim, streak:awarded ? checkIn.current : data.currentStreak ?? 0,
      longest:awarded ? checkIn.longest : data.longestStreak ?? 0,
      loginStreak:login.current, longestLoginStreak:login.longest};
  });
}

export const getDailyCheckIn = onCall({enforceAppCheck:true}, req =>
  processCheckIn(getFirestore(), checkInUser(req), false));
export const claimDailyCheckIn = onCall({enforceAppCheck:true}, req =>
  processCheckIn(getFirestore(), checkInUser(req), true));
