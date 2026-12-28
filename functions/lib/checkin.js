"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.claimDailyCheckIn = exports.getDailyCheckIn = exports.checkInDay = void 0;
exports.nextStreak = nextStreak;
exports.cycleReward = cycleReward;
exports.checkInUser = checkInUser;
exports.processCheckIn = processCheckIn;
const firestore_1 = require("firebase-admin/firestore");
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
function checkInUser(req) {
    if (!req.auth || !req.app || req.auth.token.firebase.sign_in_provider !== 'google.com') {
        throw new https_1.HttpsError('unauthenticated', 'Verified Google sign-in required');
    }
    return req.auth.uid;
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
        const lastClaim = data.lastCheckinDay ?? -1;
        const lastLogin = data.lastEligibleLoginDay ?? lastClaim;
        // Never move a day backwards if requests at midnight arrive out of order.
        if (lastLogin > today || lastClaim > today)
            throw new https_1.HttpsError('aborted', 'Refresh the current day');
        const login = nextStreak(lastLogin, data.loginStreak ?? data.currentStreak ?? 0, data.longestLoginStreak ?? data.longestStreak ?? 0, today);
        const checkIn = nextStreak(lastClaim, data.currentStreak ?? 0, data.longestStreak ?? 0, today);
        const reward = cycleReward(checkIn.current);
        const existing = claim && lastClaim < today ? await tx.get(ledger) : null;
        const awarded = Boolean(existing && !existing.exists);
        const credited = lastClaim === today || awarded || existing?.exists === true;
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
        if (Object.keys(updates).length)
            tx.update(profile, updates);
        return { serverTime: now, today, credited, awarded, amount: reward.amount, cycle: reward.cycle,
            day: credited ? today : lastClaim, streak: awarded ? checkIn.current : data.currentStreak ?? 0,
            longest: awarded ? checkIn.longest : data.longestStreak ?? 0,
            loginStreak: login.current, longestLoginStreak: login.longest };
    });
}
exports.getDailyCheckIn = (0, https_1.onCall)({ enforceAppCheck: true }, req => processCheckIn((0, firestore_1.getFirestore)(), checkInUser(req), false));
exports.claimDailyCheckIn = (0, https_1.onCall)({ enforceAppCheck: true }, req => processCheckIn((0, firestore_1.getFirestore)(), checkInUser(req), true));
