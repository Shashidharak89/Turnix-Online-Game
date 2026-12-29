package com.shashidharak.turnix

import kotlin.random.Random

object TicTacToe {
    val lines = listOf(listOf(0,1,2),listOf(3,4,5),listOf(6,7,8),listOf(0,3,6),listOf(1,4,7),listOf(2,5,8),listOf(0,4,8),listOf(2,4,6))
    fun winningLine(board: List<String>): List<Int> = lines.firstOrNull { line ->
        board[line[0]].isNotEmpty() && line.all { board[it] == board[line[0]] }
    }.orEmpty()
    fun winner(board: List<String>): String? = winningLine(board).firstOrNull()?.let { board[it] }
    fun done(board: List<String>) = winner(board) != null || board.none { it.isEmpty() }
    fun mediumMove(board: List<String>, bot: String = "O", random: Random = Random.Default): Int? {
        val free = board.indices.filter { board[it].isEmpty() }
        if (done(board)) return null
        val human = if (bot == "O") "X" else "O"
        fun tactical(mark: String) = free.firstOrNull { i -> winner(board.toMutableList().apply { this[i] = mark }) == mark }
        tactical(bot)?.let { return it }
        tactical(human)?.let { return it }
        // Deliberately fallible: prefer useful squares but not minimax.
        if (random.nextFloat() < .75f) {
            if (4 in free) return 4
            val corners = free.filter { it in listOf(0,2,6,8) }
            if (corners.isNotEmpty()) return corners.random(random)
        }
        return free.randomOrNull(random)
    }
}
data class Profile(val name: String = "Player", val email: String = "", val role: String = "user", val coins: Long? = null, val photoUrl: String = "")
data class CoinEntry(val id: String, val amount: Long, val date: Long?, val type: String = "online_win", val game: GameKind = GameKind.TicTacToe, val cycle: Int? = null)
data class Battle(
    val id: String, val board: List<String>, val xUid: String, val oUid: String,
    val names: Map<String,String>, val turnUid: String?, val status: String, val winnerUid: String?,
    val line: List<Int>, val revision: Int, val deadlineMs: Long?, val cached: Boolean, val game: GameKind = GameKind.TicTacToe,
    val arena: ArenaState? = null, val fleet: FleetBattle? = null, val rewardedUid: String? = null, val rewardAmount: Int = 0
)
