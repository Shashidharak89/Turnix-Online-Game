"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.claimDailyCheckIn = exports.getDailyCheckIn = exports.checkInUser = exports.checkInDay = void 0;
exports.nextStreak = nextStreak;
exports.cycleReward = cycleReward;
exports.processCheckIn = processCheckIn;
const firestore_1 = require("firebase-admin/firestore");
const security_js_1 = require("./security.js");
const https_1 = require("firebase-functions/v2/https");
const calendar_js_1 = require("./calendar.js");
Object.defineProperty(exports, "checkInDay", { enumerable: true, get: function () { return calendar_js_1.checkInDay; } });
const progression_js_1 = require("./progression.js");
function nextStreak(lastDay, streak, longest, today) {
    const current = lastDay === today ? Math.max(1, streak) : lastDay === today - 1 ? streak + 1 : 1;
    return { current, longest: Math.max(current, longest) };
}
function cycleReward(streak) {
    const cycle = (streak - 1) % 7 + 1;
    return { cycle, amount: cycle === 7 ? 10 : cycle };
}
exports.checkInUser = security_js_1.verifiedCaller;
function finiteInt(value, fallback) {
    return typeof value === 'number' && Number.isFinite(value) ? Math.trunc(value) : fallback;
}
async function processCheckIn(db, uid, claim, now = Date.now()) {
    const today = (0, calendar_js_1.checkInDay)(now);
    const profile = db.doc(`users/${uid}`);
    // The user-scoped path and existing day ID preserve legacy ledger and mission compatibility.
    const ledger = profile.collection('coinTransactions').doc(`checkin-${today}`);
    return db.runTransaction(async (tx) => {
        const snap = await tx.get(profile);
        if (!snap.exists)
            throw new https_1.HttpsError('failed-precondition', 'Profile unavailable');
        const data = snap.data();
        const lastClaim = finiteInt(data.lastCheckinDay, -1);
        const lastLogin = finiteInt(data.lastEligibleLoginDay, lastClaim);
        const currentStreak = finiteInt(data.currentStreak, 0);
        const longestStreak = finiteInt(data.longestStreak, 0);
        const existingLoginStreak = finiteInt(data.loginStreak, currentStreak);
        const existingLongestLogin = finiteInt(data.longestLoginStreak, longestStreak);
        // Never move a day backwards if requests at midnight arrive out of order.
        if (lastLogin > today || lastClaim > today)
            throw new https_1.HttpsError('aborted', 'Refresh the current day');
        const login = nextStreak(lastLogin, existingLoginStreak, existingLongestLogin, today);
        const checkIn = nextStreak(lastClaim, currentStreak, longestStreak, today);
        const reward = cycleReward(checkIn.current);
        const existing = claim && lastClaim < today ? await tx.get(ledger) : null;
        const awarded = Boolean(existing && !existing.exists);
        const ledgerAlreadyExists = existing?.exists === true;
        const credited = lastClaim === today || awarded || ledgerAlreadyExists;
        const updates = {};
        if (data.lastEligibleLoginDay !== today) {
            Object.assign(updates, { lastEligibleLoginDay: today, loginStreak: login.current,
                longestLoginStreak: login.longest, lastEligibleLoginAt: firestore_1.FieldValue.serverTimestamp() });
        }
        if (awarded) {
            (0, progression_js_1.recordMissionEvent)(tx, profile, now);
            tx.create(ledger, { type: 'daily_checkin', day: today, cycle: reward.cycle,
                amount: reward.amount, createdAt: firestore_1.FieldValue.serverTimestamp() });
            Object.assign(updates, { lastCheckinDay: today, lastCheckinAt: firestore_1.FieldValue.serverTimestamp(),
                currentStreak: checkIn.current, longestStreak: checkIn.longest, rewardCycle: reward.cycle,
                coins: firestore_1.FieldValue.increment(reward.amount) });
        }
        else if (ledgerAlreadyExists && lastClaim < today) {
            // Repair stale profile marker without paying a duplicate reward.
            Object.assign(updates, { lastCheckinDay: today, currentStreak: checkIn.current,
                longestStreak: checkIn.longest, rewardCycle: reward.cycle });
        }
        if (Object.keys(updates).length)
            tx.update(profile, updates);
        const syncedStreak = awarded || (ledgerAlreadyExists && lastClaim < today)
            ? checkIn.current : currentStreak;
        const syncedLongest = awarded || (ledgerAlreadyExists && lastClaim < today)
            ? checkIn.longest : longestStreak;
        return { serverTime: now, today, credited, awarded, amount: reward.amount, cycle: reward.cycle,
            day: credited ? today : lastClaim, streak: syncedStreak,
            longest: syncedLongest,
            loginStreak: login.current, longestLoginStreak: login.longest };
    });
}
exports.getDailyCheckIn = (0, https_1.onCall)(security_js_1.callableOptions, async (req) => processCheckIn((0, firestore_1.getFirestore)(), await (0, security_js_1.guardedCaller)(req, 'economy'), false));
exports.claimDailyCheckIn = (0, https_1.onCall)(security_js_1.callableOptions, async (req) => processCheckIn((0, firestore_1.getFirestore)(), await (0, security_js_1.guardedCaller)(req, 'economy'), true));
