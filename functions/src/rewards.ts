import {recordMissionEvent} from "./progression.js";
import {planReferralProgress} from './referrals.js';
import {FieldValue, type DocumentSnapshot, type Transaction} from 'firebase-admin/firestore';
import {recordLeaderboardWin} from './leaderboard.js';
import {HttpsError} from 'firebase-functions/v2/https';
import {replay, type Game, type Move, type Fleets} from './games.js';

export function verifiedResult(match: DocumentSnapshot, uid: string, moves: readonly Move[], layouts?: Fleets) {
  const players = match.get('playerIds') as [string, string] | undefined;
  if (!players?.includes(uid)) throw new HttpsError('permission-denied', 'Match unavailable');
  if (match.get('protocolVersion') !== 1 || match.get('mode') !== 'random' ||
      !['active', 'won', 'draw'].includes(match.get('status'))) {
    throw new HttpsError('failed-precondition', 'Match is not eligible for finalization');
  }
  const state = replay(match.get('game') as Game, players, moves, layouts);
  if (!state.ended) throw new HttpsError('failed-precondition', 'Match is incomplete');
  return state;
}

export async function settleReward(
  tx: Transaction, match: DocumentSnapshot, uid: string, moves: readonly Move[], layouts?: Fleets, completedAt = Date.now(),
) {
  const state = verifiedResult(match, uid, moves, layouts);
  const winner = state.winnerUid;
  const previous = match.get('reward');
  if (previous) return previous as {winnerUid: string | null; amount: number};
  const reward = {winnerUid: winner, amount: winner === null ? 0 : 10};
  const applyReferrals = await planReferralProgress(tx, match.ref.firestore, match.get('playerIds'), completedAt);
  if (winner !== null) {
    const wallet = match.ref.firestore.doc(`users/${winner}`);
    const ledger = wallet.collection('coinTransactions').doc(`online-${match.id}`);
    const profile = await tx.get(wallet);
    if (!profile.exists) throw new HttpsError('failed-precondition', 'Winner wallet unavailable');
    await recordLeaderboardWin(tx, match.ref.firestore, match.get('playerIds'), winner, profile, completedAt);
    recordMissionEvent(tx, wallet, completedAt, match.get("game"));
    tx.create(ledger, {
      type: 'online_win', amount: reward.amount, matchId: match.id,
      gameId: match.get('game') === 'ticTacToe' ? 'tic_tac_toe' : match.get('game'),
      createdAt: FieldValue.serverTimestamp(),
    });
    tx.update(wallet, {coins: FieldValue.increment(reward.amount), verifiedOnlineWins: FieldValue.increment(1)});
  }
  applyReferrals();
  tx.update(match.ref, {reward, finalizedAt: FieldValue.serverTimestamp()});
  return reward;
}
