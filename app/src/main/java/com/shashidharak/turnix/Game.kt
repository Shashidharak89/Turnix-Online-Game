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
data class CoinEntry(
    val id: String,
    val amount: Long,
    val date: Long?,
    val type: String = "online_win",
    val game: GameKind = GameKind.TicTacToe,
    val cycle: Int? = null,
    val description: String? = null,
)

/** Explicit UI states for Coin Transaction History. */
sealed interface HistoryUiState {
    data object Loading : HistoryUiState
    data class CachedSyncing(val entries: List<CoinEntry>) : HistoryUiState
    data class Loaded(val entries: List<CoinEntry>) : HistoryUiState
    data object Empty : HistoryUiState
    data class Offline(val entries: List<CoinEntry>) : HistoryUiState
    data class Error(
        val message: String,
        val errorCode: String,
        val cachedEntries: List<CoinEntry> = emptyList(),
    ) : HistoryUiState
    data class Refreshing(val entries: List<CoinEntry>) : HistoryUiState
    data class LoadingMore(val entries: List<CoinEntry>) : HistoryUiState
}

internal fun parseCoinEntry(id: String, data: Map<String, Any?>, timestampMillis: Long?): CoinEntry {
    val amount = (data["amount"] as? Number)?.toLong() ?: 0L
    val cycle = (data["cycle"] as? Number)?.toInt()
    val type = (data["type"] as? String)?.takeIf { it.isNotBlank() } ?: "online_win"
    val game = GameKind.fromId(data["gameId"] as? String)
    val description = (data["description"] as? String)?.takeIf { it.isNotBlank() }
    return CoinEntry(
        id = id,
        amount = amount,
        date = timestampMillis,
        type = type,
        game = game,
        cycle = cycle,
        description = description,
    )
}

internal fun mergeCoinEntries(head: List<CoinEntry>, older: List<CoinEntry>): List<CoinEntry> =
    (head + older)
        .distinctBy { it.id }
        .sortedWith(compareByDescending<CoinEntry> { it.date ?: Long.MIN_VALUE }.thenBy { it.id })

internal fun resolveHistorySnapshotState(
    entries: List<CoinEntry>,
    isFromCache: Boolean,
    hasNetwork: Boolean,
): HistoryUiState = when {
    !isFromCache && entries.isEmpty() -> HistoryUiState.Empty
    !isFromCache -> HistoryUiState.Loaded(entries)
    !hasNetwork -> HistoryUiState.Offline(entries)
    entries.isEmpty() -> HistoryUiState.Loading
    else -> HistoryUiState.CachedSyncing(entries)
}
data class Battle(
    val id: String, val board: List<String>, val xUid: String, val oUid: String,
    val names: Map<String,String>, val turnUid: String?, val status: String, val winnerUid: String?,
    val line: List<Int>, val revision: Int, val deadlineMs: Long?, val cached: Boolean, val game: GameKind = GameKind.TicTacToe,
    val arena: ArenaState? = null, val fleet: FleetBattle? = null, val rewardedUid: String? = null, val rewardAmount: Int = 0
)
