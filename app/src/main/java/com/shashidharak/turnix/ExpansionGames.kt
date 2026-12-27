package com.shashidharak.turnix

import kotlin.random.Random

enum class GameKind(val id: String, val title: String, val art: Int, val instructions: String,
                    val online: Boolean = true) {
    TicTacToe("tic_tac_toe", "Tic Tac Toe", R.drawable.turnix_game_0, "Get three matching marks in a row."),
    ConnectFour("connect_four", "Connect Four", R.drawable.turnix_game_1, "Drop a disc into a column. Connect four in a row on the 6 × 5 board."),
    HeroDuel("hero_duel", "Hero Duel", R.drawable.turnix_game_2, "Attack, guard, heal or use power. Deplete the rival’s HP or lead after 16 turns."),
    NumberDuel("number_duel", "Number Duel", R.drawable.turnix_game_3, "Add 1 to 4 to the shared total. Reach exactly 21."),
    Dots("dots_and_boxes", "Dots & Boxes", R.drawable.turnix_game_4, "Draw one edge per turn. Complete the most boxes to win."),
    Battleship("mini_battleship", "Mini Battleship", R.drawable.turnix_game_5, "Place two ships of length two, then take turns firing at a 4 × 4 fleet.");

    val queueId get() = if (this == TicTacToe) "ticTacToe" else id
    val rulesVersion get() = 1

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: TicTacToe
    }
}

data class ArenaState(
    val cells: List<Int> = emptyList(),
    val stats: List<Int> = emptyList(),
    val ply: Int = 0,
    val winner: Int = 0,
    val ended: Boolean = false,
    val line: List<Int> = emptyList(),
    val recent: List<Int> = emptyList()
) {
    val turn get() = ply % 2 + 1
}

object Arena {
    val connectLines = buildList {
        for ((dr, dc) in listOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)) {
            for (r in 0..4) for (c in 0..5) {
                if (r + 3 * dr in 0..4 && c + 3 * dc in 0..5) {
                    add(List(4) { i -> (r + i * dr) * 6 + c + i * dc })
                }
            }
        }
    }
    val boxes = listOf(listOf(0, 2, 6, 7), listOf(1, 3, 7, 8), listOf(2, 4, 9, 10), listOf(3, 5, 10, 11))

    fun initial(game: GameKind) = when (game) {
        GameKind.ConnectFour -> ArenaState(cells = List(30) { 0 })
        GameKind.HeroDuel -> ArenaState(stats = listOf(80, 2, 0, 80, 2, 0))
        GameKind.NumberDuel -> ArenaState(stats = listOf(0))
        GameKind.Dots -> ArenaState(cells = List(12) { 0 }, stats = List(4) { 0 })
        else -> error("Uses its own engine")
    }

    fun legal(game: GameKind, s: ArenaState, player: Int = s.turn): List<Int> {
        if (s.ended) return emptyList()
        val i = (player - 1) * 3
        return when (game) {
            GameKind.ConnectFour -> (0..5).filter { s.cells[it] == 0 }
            GameKind.HeroDuel -> buildList {
                add(0)
                if (s.stats[i + 2] == 0) add(1)
                if (s.stats[i] < 80 && s.stats[i + 1] > 0) add(2)
                if (s.stats[i + 1] >= 2) add(3)
            }
            GameKind.NumberDuel -> (1..4).filter { s.stats[0] + it <= 21 }
            GameKind.Dots -> s.cells.indices.filter { s.cells[it] == 0 }
            else -> emptyList()
        }
    }

    fun play(game: GameKind, s: ArenaState, action: Int, player: Int = s.turn): ArenaState {
        require(action in legal(game, s, player))
        val cells = s.cells.toMutableList()
        val stats = s.stats.toMutableList()
        val ply = s.ply + 1
        var line = emptyList<Int>()
        var winner = 0
        val opponent = 3 - player
        val ended = when (game) {
            GameKind.ConnectFour -> {
                val cell = (4 downTo 0).map { it * 6 + action }.first { cells[it] == 0 }
                cells[cell] = player
                line = connectLines.firstOrNull { cell in it && it.all { c -> cells[c] == player } }.orEmpty()
                if (line.isNotEmpty()) winner = player
                winner != 0 || ply == 30
            }
            GameKind.HeroDuel -> {
                val i = (player - 1) * 3
                val j = (opponent - 1) * 3
                when (action) {
                    1 -> stats[i + 2] = 1
                    2 -> { stats[i] = (stats[i] + 10).coerceAtMost(80); stats[i + 1]-- }
                    else -> {
                        val damage = if (action == 0) 15 else 24
                        stats[i + 1] = if (action == 0) (stats[i + 1] + 1).coerceAtMost(3) else stats[i + 1] - 2
                        stats[j] = (stats[j] - if (stats[j + 2] == 1) damage / 2 else damage).coerceAtLeast(0)
                        stats[j + 2] = 0
                    }
                }
                if (stats[j] == 0) winner = player
                else if (ply == 16) winner = scoreWinner(stats[0], stats[3])
                winner != 0 || ply == 16
            }
            GameKind.NumberDuel -> {
                stats[0] += action
                if (stats[0] == 21) winner = player
                winner != 0
            }
            GameKind.Dots -> {
                cells[action] = player
                boxes.forEachIndexed { index, edges ->
                    if (stats[index] == 0 && edges.all { cells[it] != 0 }) stats[index] = player
                }
                if (ply == 12) winner = scoreWinner(stats.count { it == 1 }, stats.count { it == 2 })
                ply == 12
            }
            else -> error("Uses its own engine")
        }
        return ArenaState(cells, stats, ply, winner, ended, line, (s.recent + action).takeLast(4))
    }

    private fun scoreWinner(first: Int, second: Int) = when {
        first > second -> 1
        second > first -> 2
        else -> 0
    }

    fun bot(game: GameKind, s: ArenaState, random: Random = Random.Default): Int? {
        val actions = legal(game, s)
        if (actions.isEmpty()) return null
        val player = s.turn
        actions.firstOrNull { play(game, s, it).winner == player }?.let { return it }
        return when (game) {
            GameKind.ConnectFour -> {
                val safe = actions.filter { action ->
                    val next = play(game, s, action)
                    legal(game, next).none { play(game, next, it).winner == next.turn }
                }.ifEmpty { actions }
                if (random.nextInt(5) == 0) safe.random(random)
                else safe.shuffled(random).minBy { kotlin.math.abs(it * 2 - 5) }
            }
            GameKind.HeroDuel -> {
                val i = (player - 1) * 3
                when {
                    2 in actions && s.stats[i] <= 32 -> 2
                    1 in actions && random.nextInt(6) == 0 -> 1
                    3 in actions && random.nextInt(4) != 0 -> 3
                    else -> 0
                }
            }
            GameKind.NumberDuel -> actions.firstOrNull { (21 - s.stats[0] - it) % 5 == 0 }
                ?.takeIf { random.nextInt(5) != 0 } ?: actions.random(random)
            GameKind.Dots -> {
                actions.firstOrNull { play(game, s, it).stats != s.stats } ?: actions
                    .filter { edge -> boxes.none { edge in it && it.count { e -> s.cells[e] != 0 } == 2 } }
                    .ifEmpty { actions }.random(random)
            }
            else -> null
        }
    }
}

data class Fleet(val ships: List<Pair<Int, Int>>) {
    val occupied get() = ships.flatMap { listOf(it.first, it.second) }.toSet()
    val valid get() = ships.size == 2 && occupied.size == 4 && ships.all { (a, b) -> adjacent(a, b) }

    companion object {
        fun adjacent(a: Int, b: Int) = a in 0..15 && b in 0..15 &&
            kotlin.math.abs(a / 4 - b / 4) + kotlin.math.abs(a % 4 - b % 4) == 1

        fun random(random: Random = Random.Default): Fleet {
            val options = (0..15).flatMap { a -> (a + 1..15).filter { adjacent(a, it) }.map { a to it } }
            val ship = options.random(random)
            return Fleet(listOf(ship, options.filter { ship.first !in listOf(it.first, it.second) &&
                ship.second !in listOf(it.first, it.second) }.random(random)))
        }

        fun botShot(shots: Set<Int>, hits: Set<Int>, random: Random = Random.Default): Int? {
            val options = (0..15).filterNot { it in shots }
            return options.filter { cell -> hits.any { adjacent(cell, it) } }
                .ifEmpty { options }.randomOrNull(random)
        }
    }
}

data class FleetPractice(
    val ships: List<Pair<Int, Int>> = emptyList(),
    val start: Int? = null,
    val enemy: Fleet? = null,
    val shots: Set<Int> = emptySet(),
    val enemyShots: Set<Int> = emptySet()
) {
    val fleet get() = Fleet(ships)
    val hits get() = shots intersect enemy?.occupied.orEmpty()
    val enemyHits get() = enemyShots intersect fleet.occupied
    val winner get() = if (hits.size == 4) 1 else if (enemyHits.size == 4) 2 else 0

    fun place(cell: Int): FleetPractice {
        if (enemy != null || ships.size == 2 || cell !in 0..15 || cell in fleet.occupied) return this
        val first = start
        return when {
            first == null -> copy(start = cell)
            first == cell -> copy(start = null)
            Fleet.adjacent(first, cell) -> copy(ships = ships + (first to cell), start = null)
            else -> copy(start = cell)
        }
    }
    fun confirm() = if (fleet.valid && enemy == null) copy(enemy = Fleet.random()) else this
    fun fire(cell: Int) = if (enemy != null && winner == 0 && cell in 0..15) copy(shots = shots + cell) else this
    fun computerFire(): FleetPractice {
        val shot = Fleet.botShot(enemyShots, enemyHits) ?: return this
        return if (winner == 0) copy(enemyShots = enemyShots + shot) else this
    }
}


data class FleetBattle(val phase: String, val ready: List<Boolean>, val shotsX: Map<Int, Int>,
                       val shotsO: Map<Int, Int>, val pending: Int) {
    fun shots(side: Int) = if (side == 1) shotsX else shotsO
}
