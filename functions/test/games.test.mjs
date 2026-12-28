import test from 'node:test';
import assert from 'node:assert/strict';
import {replay, submitMove, validFleet, InvalidMove} from '../src/games.ts';

const players = ['alice', 'bob'];
const log = actions => actions.map((action, index) => ({
  action, sequence: index + 1, uid: players[index % 2],
}));
const play = (game, actions, fleets) => replay(game, players, log(actions), fleets);
const fleets = [[[0,1],[4,5]],[[8,9],[12,13]]];

test('Tic Tac Toe wins, draws, and rejects moves after completion', () => {
  assert.equal(play('ticTacToe', [0,3,1,4,2]).winnerUid, 'alice');
  const draw = play('ticTacToe', [0,1,2,4,3,5,7,6,8]);
  assert.equal(draw.ended, true);
  assert.equal(draw.winnerUid, null);
  assert.throws(() => play('ticTacToe', [0,3,1,4,2,8]), InvalidMove);
  assert.throws(() => play('ticTacToe', [0,0]), InvalidMove);
});

test('Connect Four applies gravity, detects a win and rejects full columns', () => {
  const state = play('connect_four', [0,1,0,1,0,1,0]);
  assert.equal(state.winnerUid, 'alice');
  assert.deepEqual(state.winningLine, [6,12,18,24]);
  assert.throws(() => play('connect_four', [0,0,0,0,0,0]), InvalidMove);
});

test('Hero Duel enforces guard, energy and turn limit', () => {
  assert.deepEqual(play('hero_duel', [1,0]).stats, [73,2,0,80,3,0]);
  assert.throws(() => play('hero_duel', [3,1,3]), InvalidMove);
  assert.throws(() => play('hero_duel', [2]), InvalidMove);
  const draw = play('hero_duel', [1,1,0,0,1,1,0,0,1,1,0,0,1,1,0,0]);
  assert.equal(draw.ended, true);
  assert.equal(draw.winnerUid, null);
});

test('Number Duel requires exactly 21', () => {
  assert.equal(play('number_duel', [4,4,4,4,4,1]).winnerUid, 'bob');
  assert.throws(() => play('number_duel', [4,4,4,4,4,2]), InvalidMove);
});

test('Dots & Boxes assigns closed boxes and rejects duplicate edges', () => {
  assert.deepEqual(play('dots_and_boxes', [0,2,6,7]).stats, [2,0,0,0]);
  const complete = play('dots_and_boxes', Array.from({length:12}, (_, i) => i));
  assert.equal(complete.ended, true);
  assert.equal(complete.winnerUid, null);
  assert.throws(() => play('dots_and_boxes', [0,0]), InvalidMove);
});

test('Mini Battleship requires legal ships and derives hits from private layouts', () => {
  assert.equal(validFleet([[3,4],[8,9]]), false);
  assert.equal(validFleet([[0,1],[1,2]]), false);
  const state = play('mini_battleship', [8,15,9,14,12,13,13], fleets);
  assert.equal(state.winnerUid, 'alice');
  assert.deepEqual(state.hits, [[8,9,12,13],[]]);
  assert.throws(() => play('mini_battleship', [8,15,8], fleets), InvalidMove);
});

test('Replay rejects a foreign participant, an out-of-turn actor, a sequence gap and fractional action', () => {
  for (const move of [
    {sequence:1, uid:'intruder', action:0}, {sequence:1, uid:'bob', action:0},
    {sequence:2, uid:'alice', action:0}, {sequence:1, uid:'alice', action:0.5},
  ]) assert.throws(() => replay('ticTacToe', players, [move]), InvalidMove);
});

test('Submission accepts an identical retry but rejects a conflicting retry', () => {
  const first = submitMove('ticTacToe', players, [], 'alice', 1, 4);
  assert.equal(first.state.nextUid, 'bob');
  assert.equal(first.duplicate, false);
  assert.equal(submitMove('ticTacToe', players, first.log, 'alice', 1, 4).duplicate, true);
  assert.throws(() => submitMove('ticTacToe', players, first.log, 'alice', 1, 5), InvalidMove);
  assert.throws(() => submitMove('ticTacToe', players, first.log, 'alice', 2, 5), InvalidMove);
});
