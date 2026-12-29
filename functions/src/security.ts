import {getFirestore, Timestamp} from 'firebase-admin/firestore';
import {HttpsError, type CallableRequest} from 'firebase-functions/v2/https';

export function verifiedCaller(req: Pick<CallableRequest, 'auth' | 'app'>): string {
  if (!req.auth) throw new HttpsError('unauthenticated', 'Firebase sign-in required');
  if (req.auth.token.firebase?.sign_in_provider !== 'google.com')
    throw new HttpsError('permission-denied', 'Google sign-in required');
  // enforceAppCheck rejects requests before callable execution in production. Keep this
  // handler check explicit so emulator and non-enforced environments never conflate it
  // with Firebase Authentication failure.
  if (!req.app) throw new HttpsError('failed-precondition', 'Firebase App Check verification required');
  return req.auth.uid;
}

export const callableOptions = {enforceAppCheck:true, region:'asia-southeast1',
  minInstances:0, maxInstances:5, memory:'256MiB', timeoutSeconds:30} as const;

const defaults = {matchmaking: 12, gameplay: 90, economy: 24, referrals: 20, social: 30} as const;
export type RequestGroup = keyof typeof defaults;

export async function enforceRequestLimit(uid: string, group: RequestGroup, now = Date.now()) {
  const configured = Number(process.env[`TURNIX_LIMIT_${group.toUpperCase()}`]);
  const limit = Number.isSafeInteger(configured) && configured > 0 && configured <= 300
    ? configured : defaults[group];
  const window = Math.floor(now / 60_000);
  const db = getFirestore();
  const ref = db.collection('requestLimits').doc(uid).collection('windows').doc(`${group}-${window}`);
  await db.runTransaction(async tx => {
    const count = (await tx.get(ref)).get('count') ?? 0;
    if (count >= limit) throw new HttpsError('resource-exhausted', 'Too many requests. Try again shortly.');
    tx.set(ref, {count:count+1, expiresAt:Timestamp.fromMillis((window+3)*60_000)});
  });
}

export async function guardedCaller(req: CallableRequest, group: RequestGroup): Promise<string> {
  const uid = verifiedCaller(req);
  await enforceRequestLimit(uid,group);
  return uid;
}
