import {FieldPath, FieldValue, getFirestore, type Firestore, type Transaction} from 'firebase-admin/firestore';
import {HttpsError, onCall, type CallableRequest} from 'firebase-functions/v2/https';
import {checkInDay} from './calendar.js';

type Scope = 'd' | 'w' | 'm';
const scopes: Scope[] = ['d','w','m'];
const dayMs = 86_400_000;
const epochDay = (year: number, month: number, day = 1) => Date.UTC(year, month, day) / dayMs;

export function seasonFor(day: number) {
  const date = new Date(day * dayMs);
  return `${date.getUTCFullYear()}-Q${Math.floor(date.getUTCMonth()/3)+1}`;
}

export function missionWindow(scope: Scope, day: number) {
  const date = new Date(day * dayMs);
  const year = date.getUTCFullYear();
  const monday = day - (date.getUTCDay()+6)%7;
  const start = scope === 'd' ? day : scope === 'w' ? monday : epochDay(year,date.getUTCMonth());
  const end = scope === 'd' ? day+1 : scope === 'w' ? monday+7 : epochDay(year,date.getUTCMonth()+1);
  return {id:`${scope}-${start}`, start, end};
}

function legacySplitWeek(day: number, start: number) {
  const date = new Date(day * dayMs);
  const quarterStart = epochDay(date.getUTCFullYear(), Math.floor(date.getUTCMonth()/3)*3);
  return quarterStart > start ? `w-${quarterStart}` : null;
}

function combineProgress(main: FirebaseFirestore.DocumentData = {}, legacy?: FirebaseFirestore.DocumentData) {
  if (!legacy) return main;
  return {...main, days:(main.days ?? 0) + (legacy.days ?? 0),
    wins:games.map((_,i) => (main.wins?.[i] ?? 0) + (legacy.wins?.[i] ?? 0))};
}

export const ranks = ['Bronze','Silver','Gold','Platinum','Diamond','Legend'];
export const thresholds = [0,500,1500,3000,5000,10000];
export const rankFor = (xp: number) => ranks[thresholds.reduce((rank, threshold, index) => xp >= threshold ? index : rank, 0)];

const games = ['tic_tac_toe','connect_four','hero_duel','number_duel','dots_and_boxes','mini_battleship'];

export function recordMissionEvent(tx: Transaction, user: FirebaseFirestore.DocumentReference, now: number, game?: string) {
  // The enclosing ledger transaction creates the unique event and calls this only once.
  const gameIndex = game ? games.indexOf(game === 'ticTacToe' ? 'tic_tac_toe' : game) : -1;
  if (game && gameIndex < 0) throw new Error('Unknown mission game');
  for (const scope of scopes) {
    const window = missionWindow(scope, checkInDay(now));
    const counter = game ? `game${gameIndex}` : 'days';
    tx.set(user.collection('missionProgress').doc(window.id), {
      scope, [counter]:FieldValue.increment(1),
    }, {merge:true});
  }
}

export function missionList(scope: Scope, length: number, progress: FirebaseFirestore.DocumentData = {}) {
  const wins = games.map((_, i) => (progress.wins?.[i] ?? 0) + (progress[`game${i}`] ?? 0));
  const total = wins.reduce((a,b) => a+b,0);
  const distinct = wins.filter(count => count > 0).length;
  const days = progress.days ?? 0;
  const values: Array<[string,number,number,number]> = scope === 'd' ? [
    ['Check in today',days,1,20], ['Win 3 online battles',total,3,60], ['Win 1 Connect Four battle',wins[1],1,30],
  ] : scope === 'w' ? [
    ['Win 10 online battles',total,10,180], ['Check in on 5 days',days,5,120], ['Win in 3 distinct games',distinct,3,150],
  ] : [
    ['Win 30 online battles',total,30,500], ['Check in on 20 days',days,20,400], ['Win in 5 distinct games',distinct,5,300],
  ];
  return values.map(([name,count,target,xp],index) => ({name,count,target,xp,index}))
    .filter(mission => !(scope === 'w' && mission.index === 1 && length < mission.target));
}

async function planArchive(tx: Transaction, user: FirebaseFirestore.DocumentReference, season: string, claiming = false) {
  const meta = user.collection('progression').doc('archive');
  const checkpoint = await tx.get(meta);
  const through = checkpoint.get('before') as string | undefined;
  if (claiming && through && through > season) throw new HttpsError('failed-precondition','Season has ended');
  if (through && through >= season) return () => {};
  let query = user.collection('seasons').where(FieldPath.documentId(), '<', season);
  if (through) query = query.where(FieldPath.documentId(), '>=', through);
  const history = await tx.get(query);
  return () => {
    for (const record of history.docs) {
      const xp = record.get('xp');
      if (/^\d{4}-Q[1-4]$/.test(record.id) && Number.isSafeInteger(xp) && xp > 0 && !record.get('archivedAt')) {
        tx.update(record.ref, {rank:rankFor(xp), medal:rankFor(xp), archivedAt:FieldValue.serverTimestamp()});
      }
    }
    tx.set(meta, {before:season});
  };
}

export async function archiveSeasons(db: Firestore, uid: string, now: number) {
  await db.runTransaction(async tx => {
    const archive = await planArchive(tx, db.doc(`users/${uid}`), seasonFor(checkInDay(now)));
    archive();
  });
}

export async function claimMissionXp(db: Firestore, uid: string, scope: Scope, windowId: string, index: number, now: number) {
  if (!scopes.includes(scope) || !Number.isInteger(index) || index < 0 || index > 2 ||
      !new RegExp(`^${scope}-[0-9]+$`).test(windowId)) {
    throw new HttpsError('invalid-argument','Invalid mission');
  }
  const day = checkInDay(now);
  const window = missionWindow(scope,day);
  const season = seasonFor(day);
  const user = db.doc(`users/${uid}`);
  const id = `${windowId}-${index}`;
  return db.runTransaction(async tx => {
    const claim = user.collection('missionClaims').doc(id);
    const recorded = await tx.get(claim);
    if (recorded.exists) return {awarded:false, xp:recorded.get('xp')};
    if (window.id !== windowId) throw new HttpsError('failed-precondition','Mission period ended');
    const current = user.collection('seasons').doc(season);
    const [progress, xpRecord] = await tx.getAll(user.collection('missionProgress').doc(window.id), current);
    const legacyId = scope === 'w' ? legacySplitWeek(day, window.start) : null;
    let legacy;
    if (legacyId) {
      const [legacyClaim, legacyProgress] = await tx.getAll(
        user.collection('missionClaims').doc(`${legacyId}-${index}`),
        user.collection('missionProgress').doc(legacyId));
      if (legacyClaim.exists) return {awarded:false, xp:legacyClaim.get('xp')};
      legacy = legacyProgress.data();
    }
    const mission = missionList(scope, window.end-window.start, combineProgress(progress.data(), legacy))
      .find(item => item.index === index);
    if (!mission || mission.count < mission.target) throw new HttpsError('failed-precondition','Mission is not complete');
    const archive = await planArchive(tx,user,season,true);
    const before = xpRecord.get('xp') ?? 0;
    const after = before + mission.xp;
    archive();
    tx.create(claim, {scope, n:index, season, xp:mission.xp, createdAt:FieldValue.serverTimestamp()});
    tx.set(current, {xp:after, lastClaim:id}, {merge:true});
    return {awarded:true, xp:mission.xp, seasonalXp:after, season, rankUp:rankFor(before) !== rankFor(after), claimId:id};
  });
}

function authenticated(req: CallableRequest) {
  if (!req.auth || !req.app || req.auth.token.firebase?.sign_in_provider !== 'google.com') {
    throw new HttpsError('unauthenticated','Verified Google sign-in required');
  }
  return req.auth.uid;
}

const callable = {enforceAppCheck:true, region:'us-central1', minInstances:0, maxInstances:5};
export const refreshSeasonArchive = onCall(callable, async req => {
  await archiveSeasons(getFirestore(),authenticated(req),Date.now());
  return {ready:true};
});
export const claimMissionReward = onCall(callable, req =>
  claimMissionXp(getFirestore(),authenticated(req),req.data?.scope,req.data?.windowId ?? '',req.data?.index,Date.now()));
