import test from 'node:test';
import assert from 'node:assert/strict';
import {verifiedCaller} from '../lib/security.js';

const request = (provider = 'google.com', app = {appId:'test-app'}) => ({
  auth:{uid:'player-1',token:{firebase:{sign_in_provider:provider}}}, app,
});

test('callable caller checks distinguish Firebase auth, Google provider and App Check', () => {
  assert.throws(() => verifiedCaller({auth:null,app:{appId:'test-app'}}), {code:'unauthenticated'});
  assert.throws(() => verifiedCaller(request('password')), {code:'permission-denied'});
  assert.throws(() => verifiedCaller(request('google.com',null)), {code:'failed-precondition'});
  assert.equal(verifiedCaller(request()), 'player-1');
});
