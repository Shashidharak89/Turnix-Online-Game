import {FieldValue, getFirestore, type Firestore} from 'firebase-admin/firestore';
import {callableOptions, guardedCaller, verifiedCaller} from './security.js';
import {HttpsError, onCall} from 'firebase-functions/v2/https';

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

export const checkInUser = verifiedCaller;

function finiteInt(value: unknown, fallback: number): number {
  return typeof value === 'number' && Number.isFinite(value) ? Math.trunc(value) : fallback;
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
    const lastClaim = finiteInt(data.lastCheckinDay, -1);
    const lastLogin = finiteInt(data.lastEligibleLoginDay, lastClaim);
    const currentStreak = finiteInt(data.currentStreak, 0);
    const longestStreak = finiteInt(data.longestStreak, 0);
    const existingLoginStreak = finiteInt(data.loginStreak, currentStreak);
    const existingLongestLogin = finiteInt(data.longestLoginStreak, longestStreak);
    // Never move a day backwards if requests at midnight arrive out of order.
    if (lastLogin > today || lastClaim > today) throw new HttpsError('aborted', 'Refresh the current day');
    const login = nextStreak(lastLogin, existingLoginStreak, existingLongestLogin, today);
    const checkIn = nextStreak(lastClaim, currentStreak, longestStreak, today);
    const reward = cycleReward(checkIn.current);
    const existing = claim && lastClaim < today ? await tx.get(ledger) : null;
    const awarded = Boolean(existing && !existing.exists);
    const ledgerAlreadyExists = existing?.exists === true;
    const credited = lastClaim === today || awarded || ledgerAlreadyExists;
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
    } else if (ledgerAlreadyExists && lastClaim < today) {
      // Repair stale profile marker without paying a duplicate reward.
      Object.assign(updates, {lastCheckinDay:today, currentStreak:checkIn.current,
        longestStreak:checkIn.longest, rewardCycle:reward.cycle});
    }
    if (Object.keys(updates).length) tx.update(profile, updates);
    const syncedStreak = awarded || (ledgerAlreadyExists && lastClaim < today)
      ? checkIn.current : currentStreak;
    const syncedLongest = awarded || (ledgerAlreadyExists && lastClaim < today)
      ? checkIn.longest : longestStreak;
    return {serverTime:now, today, credited, awarded, amount:reward.amount, cycle:reward.cycle,
      day:credited ? today : lastClaim, streak:syncedStreak,
      longest:syncedLongest,
      loginStreak:login.current, longestLoginStreak:login.longest};
  });
}

export const getDailyCheckIn = onCall(callableOptions, async req =>
  processCheckIn(getFirestore(), await guardedCaller(req,'economy'), false));
export const claimDailyCheckIn = onCall(callableOptions, async req =>
  processCheckIn(getFirestore(), await guardedCaller(req,'economy'), true));
