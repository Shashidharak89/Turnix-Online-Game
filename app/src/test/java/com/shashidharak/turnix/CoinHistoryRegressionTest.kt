package com.shashidharak.turnix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoinHistoryRegressionTest {

    @Test
    fun onlineUserWithEmptyInitialCacheStaysLoadingNotOfflineOrEmpty() {
        val state = resolveHistorySnapshotState(
            entries = emptyList(),
            isFromCache = true,
            hasNetwork = true,
        )
        assertEquals(HistoryUiState.Loading, state)
    }

    @Test
    fun cachedSnapshotFollowedByServerSnapshotTransitionsProperly() {
        val cachedEntry = CoinEntry("tx-1", 10, 1_000L, "online_win", GameKind.TicTacToe)
        val cachedState = resolveHistorySnapshotState(
            entries = listOf(cachedEntry),
            isFromCache = true,
            hasNetwork = true,
        )
        assertTrue(cachedState is HistoryUiState.CachedSyncing)
        assertEquals(listOf(cachedEntry), (cachedState as HistoryUiState.CachedSyncing).entries)

        val serverState = resolveHistorySnapshotState(
            entries = listOf(cachedEntry),
            isFromCache = false,
            hasNetwork = true,
        )
        assertTrue(serverState is HistoryUiState.Loaded)
        assertEquals(listOf(cachedEntry), (serverState as HistoryUiState.Loaded).entries)
    }

    @Test
    fun serverConfirmedEmptyHistoryShowsEmptyOnlyWhenNotFromCache() {
        val state = resolveHistorySnapshotState(
            entries = emptyList(),
            isFromCache = false,
            hasNetwork = true,
        )
        assertEquals(HistoryUiState.Empty, state)
    }

    @Test
    fun genuineOfflineModeHandlesWithAndWithoutCachedEntries() {
        val cachedEntry = CoinEntry("tx-1", 5, 2_000L, "daily_checkin", cycle = 5)
        val offlineWithCache = resolveHistorySnapshotState(
            entries = listOf(cachedEntry),
            isFromCache = true,
            hasNetwork = false,
        )
        assertTrue(offlineWithCache is HistoryUiState.Offline)
        assertEquals(1, (offlineWithCache as HistoryUiState.Offline).entries.size)

        val offlineEmpty = resolveHistorySnapshotState(
            entries = emptyList(),
            isFromCache = true,
            hasNetwork = false,
        )
        assertTrue(offlineEmpty is HistoryUiState.Offline)
        assertTrue((offlineEmpty as HistoryUiState.Offline).entries.isEmpty())
    }

    @Test
    fun legacyTransactionRecordsParseSafelyWithoutDroppingOptionalFields() {
        val entry = parseCoinEntry(
            id = "legacy-1",
            data = mapOf("amount" to 10.0, "type" to "daily_checkin"),
            timestampMillis = null,
        )
        assertEquals("legacy-1", entry.id)
        assertEquals(10L, entry.amount)
        assertEquals("daily_checkin", entry.type)
        assertNull(entry.date)
        assertNull(entry.cycle)

        val fallback = parseCoinEntry(
            id = "legacy-2",
            data = emptyMap(),
            timestampMillis = 1234L,
        )
        assertEquals(0L, fallback.amount)
        assertEquals("online_win", fallback.type)
        assertEquals(1234L, fallback.date)
    }

    @Test
    fun mergingHeadAndOlderDeduplicatesAndSortsNewestFirst() {
        val newer = CoinEntry("tx-3", 1, 3_000L, "daily_checkin", cycle = 1)
        val middle = CoinEntry("tx-2", 10, 2_000L, "online_win", GameKind.ConnectFour)
        val older = CoinEntry("tx-1", 5, 1_000L, "daily_checkin", cycle = 5)
        val duplicate = CoinEntry("tx-2", 10, 2_000L, "online_win", GameKind.ConnectFour)

        val merged = mergeCoinEntries(head = listOf(newer, middle), older = listOf(duplicate, older))
        assertEquals(listOf("tx-3", "tx-2", "tx-1"), merged.map { it.id })
    }

    @Test
    fun permissionDeniedIsNotMisclassifiedAsOffline() {
        val msg = FirebaseDiagnostics.messageForCode("PERMISSION_DENIED", "fallback")
        assertTrue(msg.contains("denied access"))
        assertFalse(msg.lowercase().contains("offline"))
    }

    @Test
    fun historyUiStateSupportsAllEightRequiredStates() {
        val entry = CoinEntry("tx-1", 10, 5_000L)
        val all: List<HistoryUiState> = listOf(
            HistoryUiState.Loading,
            HistoryUiState.CachedSyncing(listOf(entry)),
            HistoryUiState.Loaded(listOf(entry)),
            HistoryUiState.Empty,
            HistoryUiState.Offline(emptyList()),
            HistoryUiState.Error("Denied", "PERMISSION_DENIED", listOf(entry)),
            HistoryUiState.Refreshing(listOf(entry)),
            HistoryUiState.LoadingMore(listOf(entry)),
        )
        assertEquals(8, all.size)
    }
}
