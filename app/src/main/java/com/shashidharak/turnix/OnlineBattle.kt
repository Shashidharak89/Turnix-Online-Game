package com.shashidharak.turnix

internal fun readOnlineBattle(id: String, data: Map<*, *>, cached: Boolean): Battle? {
    val players = data["playerIds"] as? List<*> ?: return null
    val first = players.getOrNull(0) as? String ?: return null
    val second = players.getOrNull(1) as? String ?: return null
    val game = GameKind.fromId(data["game"] as? String)
    val state = (data["gameState"] as? Map<*, *>).orEmpty()
    val status = data["status"] as? String ?: return null
    val sequence = (state["sequence"] as? Number)?.toInt() ?: 0
    val winner = state["winnerUid"] as? String
    fun ints(key: String) = (state[key] as? List<*>).orEmpty().mapNotNull { (it as? Number)?.toInt() }
    fun shots(key: String): Map<Int, Int> {
        val value = state[key]
        val entries = when (value) {
            is Map<*, *> -> value.entries.mapNotNull { entry ->
                (entry.key as? String)?.toIntOrNull()?.let { it to entry.value }
            }
            is List<*> -> value.mapIndexed { index, shot -> index to shot }
            else -> emptyList()
        }
        return entries.mapNotNull { (cell, shot) -> (shot as? Number)?.toInt()?.let { cell to it } }.toMap()
    }
    val line = ints("winningLine")
    val cells = ints("board")
    val board = if (game == GameKind.TicTacToe) {
        if (cells.size != 9) return null
        cells.map { when (it) { 1 -> "X"; 2 -> "O"; else -> "" } }
    } else emptyList()
    val fleet = if (game == GameKind.Battleship) {
        val ready = (data["ready"] as? List<*>).orEmpty().map { it == true }
        if (ready.size != 2) return null
        FleetBattle(if (ready.all { it }) "shot" else "setup", ready, shots("shotsX"), shots("shotsO"), -1)
    } else null
    val arena = if (game != GameKind.TicTacToe && fleet == null) {
        ArenaState(cells, ints("stats"), sequence, when (winner) { first -> 1; second -> 2; else -> 0 },
            status != "active", line, ints("recent"))
    } else null
    val names = (data["names"] as? Map<*, *>).orEmpty().mapNotNull { (key, value) ->
        if (key is String && value is String) key to value else null
    }.toMap()
    val reward = data["reward"] as? Map<*, *>
    return Battle(id, board, first, second, names, state["nextUid"] as? String, status,
        winner, line, sequence, (data["deadlineMs"] as? Number)?.toLong(), cached, game, arena, fleet,
        reward?.get("winnerUid") as? String, (reward?.get("amount") as? Number)?.toInt() ?: 0)
}

internal fun Battle.confirmedReward(uid: String?): Boolean =
    uid != null && !cached && status == "won" && rewardedUid == uid && rewardAmount == 10
