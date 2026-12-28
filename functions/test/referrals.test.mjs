import assert from 'node:assert/strict';
import test from 'node:test';
import {initializeApp, deleteApp} from 'firebase-admin/app';
import {getFirestore} from 'firebase-admin/firestore';
import {referralCode, attribute, planReferralProgress, reviewReferral, requireReferralAdmin} from '../lib/referrals.js';

test('approval requires the explicit administrator claim', () => {
  assert.throws(() => requireReferralAdmin(undefined), {code:'permission-denied'});
  assert.throws(() => requireReferralAdmin('true'), {code:'permission-denied'});
  assert.doesNotThrow(() => requireReferralAdmin(true));
});

test('referral lifecycle, concurrency and manual reward gate', {skip: !process.env.FIRESTORE_EMULATOR_HOST}, async () => {
  const app = initializeApp({projectId:'demo-turnix'}, 'referral-test');
  try {
    const db = getFirestore(app);
    const now = Date.now();
    const invite = await referralCode(db, 'inviter', () => 'AABBCCDDEEFF');
    const attempts = ['AABBCCDDEEFF', '112233445566'];
    assert.equal(await referralCode(db,'another', () => attempts.shift()), '112233445566');
    assert.equal(await referralCode(db,'inviter'), invite);
    await assert.rejects(attribute(db,'unrelated','AAAAAAAAAAAA',now,now), {code:'not-found'});
    await assert.rejects(attribute(db,'inviter',invite,now,now), {code:'failed-precondition'});
    await assert.rejects(attribute(db,'old',invite,now-86_400_000,now), {code:'failed-precondition'});
    await Promise.all([attribute(db,'newbie',invite,now,now),attribute(db,'newbie',invite,now,now)]);
    await assert.rejects(attribute(db,'newbie','112233445566',now,now), {code:'failed-precondition'});
    const stats = db.doc('referralStats/inviter');
    assert.equal((await stats.get()).get('total'), 1);
    const record = db.doc('referrals/newbie');
    const progress = (other, time = now + 15 * 60_000) => db.runTransaction(async tx => {
      const apply = await planReferralProgress(tx, db, ['newbie',other], time);
      apply();
    });
    await progress('inviter');
    assert.equal((await record.get()).get('progress'), 0);
    await Promise.all(['x','y','x','z'].map(opponent => progress(opponent)));
    assert.equal((await record.get()).get('progress'), 3);
    assert.equal((await record.get()).get('status'), 'qualified');
    assert.equal((await stats.get()).get('qualified'), 1);
    await assert.rejects(reviewReferral(db,'inviter','newbie','approve'), {code:'permission-denied'});
    await reviewReferral(db,'admin','newbie','approve');
    await assert.rejects(reviewReferral(db,'admin','newbie','credit'), {code:'failed-precondition'});
    await db.doc('users/inviter').set({coins:0});
    await db.doc('referralConfig/rewards').set({manualPayoutsEnabled:true});
    await assert.rejects(reviewReferral(db,'admin','newbie','credit'), {code:'failed-precondition'});
    process.env.TURNIX_ENABLE_REFERRAL_CREDIT = 'true';
    await Promise.all(['admin','second-admin'].map(admin => reviewReferral(db,admin,'newbie','credit')));
    assert.equal((await db.doc('users/inviter').get()).get('coins'), 50);
    assert.equal((await db.doc('users/inviter/coinTransactions/referral-newbie').get()).get('amount'), 50);
    assert.equal((await record.get()).get('status'), 'rewarded');
  } finally { delete process.env.TURNIX_ENABLE_REFERRAL_CREDIT; await deleteApp(app); }
});
