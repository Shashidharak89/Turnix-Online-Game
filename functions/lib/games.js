"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.InvalidMove = exports.games = void 0;
exports.validFleet = validFleet;
exports.replay = replay;
exports.submitMove = submitMove;
exports.games = [
    'ticTacToe', 'connect_four', 'hero_duel', 'number_duel', 'dots_and_boxes', 'mini_battleship',
];
class InvalidMove extends Error {
}
exports.InvalidMove = InvalidMove;
function validFleet(fleet) {
    return fleet.length === 2 && new Set(fleet.flat()).size === 4 && fleet.every(pair => {
        const [a, b] = pair;
        return pair.length === 2 && pair.every(cell => Number.isInteger(cell) && cell >= 0 && cell < 16)
            && Math.abs(Math.floor(a / 4) - Math.floor(b / 4)) + Math.abs(a % 4 - b % 4) === 1;
    });
}
function lines(rows, columns, length) {
    const result = [];
    for (const [dr, dc] of [[0, 1], [1, 0], [1, 1], [1, -1]]) {
        for (let row = 0; row < rows; row++) {
            for (let col = 0; col < columns; col++) {
                const endRow = row + (length - 1) * dr;
                const endCol = col + (length - 1) * dc;
                if (endRow < rows && endCol >= 0 && endCol < columns) {
                    result.push(Array.from({ length }, (_, i) => (row + i * dr) * columns + col + i * dc));
                }
            }
        }
    }
    return result;
}
const ticTacToeLines = lines(3, 3, 3);
const connectLines = lines(5, 6, 4);
const boxes = [[0, 2, 6, 7], [1, 3, 7, 8], [2, 4, 9, 10], [3, 5, 10, 11]];
const boardSizes = { ticTacToe: 9, connect_four: 30, dots_and_boxes: 12 };
function check(condition, message) {
    if (!condition)
        throw new InvalidMove(message);
}
function scoreWinner(first, second) {
    if (first === second)
        return null;
    return first > second ? 1 : 2;
}
/** Replay a server-owned log. Incoming actions must be stamped with the authenticated UID. */
function replay(game, players, log, fleets) {
    check(exports.games.includes(game), 'Unknown game');
    check(players.length === 2 && players[0] && players[1] && players[0] !== players[1], 'Invalid participants');
    check(log.length <= 32, 'Too many moves');
    if (game === 'mini_battleship') {
        check(fleets?.length === 2 && fleets.every(validFleet), 'Invalid fleet layout');
    }
    const board = Array(boardSizes[game] ?? 0).fill(0);
    const stats = game === 'hero_duel' ? [80, 2, 0, 80, 2, 0]
        : game === 'number_duel' ? [0] : game === 'dots_and_boxes' ? [0, 0, 0, 0] : [];
    const shots = [[], []];
    const hits = [[], []];
    let winningLine = [];
    let winner = null;
    let ended = false;
    for (const [index, move] of log.entries()) {
        const side = index % 2;
        const player = side === 0 ? 1 : 2;
        const sequence = index + 1;
        const action = move.action;
        check(!ended && move.sequence === sequence && move.uid === players[side], 'Invalid move order');
        check(Number.isSafeInteger(action), 'Action must be an integer');
        switch (game) {
            case 'ticTacToe':
            case 'connect_four': {
                let cell = action;
                if (game === 'connect_four') {
                    check(action >= 0 && action < 6 && board[action] === 0, 'Column unavailable');
                    cell = 24 + action;
                    while (board[cell] !== 0)
                        cell -= 6;
                }
                check(board[cell] === 0, 'Cell unavailable');
                board[cell] = player;
                const candidates = game === 'ticTacToe' ? ticTacToeLines : connectLines;
                winningLine = candidates.find(line => line.every(i => board[i] === player)) ?? [];
                if (winningLine.length)
                    winner = player;
                ended = winner !== null || sequence === board.length;
                break;
            }
            case 'number_duel':
                check(action >= 1 && action <= 4 && stats[0] + action <= 21, 'Invalid addition');
                stats[0] += action;
                if (stats[0] === 21)
                    winner = player;
                ended = winner !== null;
                break;
            case 'dots_and_boxes':
                check(board[action] === 0, 'Edge unavailable');
                board[action] = player;
                boxes.forEach((edges, box) => {
                    if (!stats[box] && edges.every(edge => board[edge] !== 0))
                        stats[box] = player;
                });
                ended = sequence === board.length;
                if (ended)
                    winner = scoreWinner(stats.filter(owner => owner === 1).length, stats.filter(owner => owner === 2).length);
                break;
            case 'hero_duel': {
                const own = side * 3;
                const enemy = (1 - side) * 3;
                switch (action) {
                    case 1:
                        check(stats[own + 2] === 0, 'Already guarding');
                        stats[own + 2] = 1;
                        break;
                    case 2:
                        check(stats[own] < 80 && stats[own + 1] > 0, 'Heal unavailable');
                        stats[own] = Math.min(80, stats[own] + 10);
                        stats[own + 1]--;
                        break;
                    case 0:
                    case 3: {
                        check(action === 0 || stats[own + 1] >= 2, 'Power unavailable');
                        const damage = action === 0 ? 15 : 24;
                        stats[own + 1] = action === 0 ? Math.min(3, stats[own + 1] + 1) : stats[own + 1] - 2;
                        stats[enemy] = Math.max(0, stats[enemy] - (stats[enemy + 2] ? Math.floor(damage / 2) : damage));
                        stats[enemy + 2] = 0;
                        break;
                    }
                    default: throw new InvalidMove('Unknown hero action');
                }
                if (stats[enemy] === 0)
                    winner = player;
                else if (sequence === 16)
                    winner = scoreWinner(stats[0], stats[3]);
                ended = winner !== null || sequence === 16;
                break;
            }
            case 'mini_battleship':
                check(action >= 0 && action < 16 && !shots[side].includes(action), 'Shot unavailable');
                shots[side].push(action);
                if (fleets[1 - side].some(ship => ship.includes(action)))
                    hits[side].push(action);
                if (hits[side].length === 4)
                    winner = player;
                ended = winner !== null;
                break;
        }
    }
    return {
        sequence: log.length, nextUid: ended ? null : players[log.length % 2],
        ended, winnerUid: winner === null ? null : players[winner - 1],
        board, stats, winningLine, shots, hits,
    };
}
/** Apply inside a transaction that reads and writes the match's server-owned log. */
function submitMove(game, players, log, authenticatedUid, sequence, action, fleets) {
    check(players.includes(authenticatedUid), 'Caller is not a participant');
    check(Number.isSafeInteger(sequence) && sequence >= 1, 'Invalid sequence');
    const previous = log[sequence - 1];
    if (previous) {
        check(previous.uid === authenticatedUid && previous.action === action, 'Sequence already used');
        return { log, state: replay(game, players, log, fleets), duplicate: true };
    }
    check(sequence === log.length + 1, 'Sequence gap');
    const updated = [...log, { uid: authenticatedUid, sequence, action }];
    return { log: updated, state: replay(game, players, updated, fleets), duplicate: false };
}
