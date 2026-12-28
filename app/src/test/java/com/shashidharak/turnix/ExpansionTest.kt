package com.shashidharak.turnix

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.random.Random

class ExpansionTest {
    @Test fun connectFourUsesGravityAndAll39Windows() {
        assertEquals(39, Arena.connectLines.distinct().size)
        val start = Arena.initial(GameKind.ConnectFour)
        val first = Arena.play(GameKind.ConnectFour,start,3)
        assertEquals(1,first.cells[27])
        assertEquals(0,first.cells[21])
        assertEquals(2,Arena.play(GameKind.ConnectFour,first,3).cells[21])
        for (window in Arena.connectLines) {
            val cells = MutableList(30) { 0 }
            for (cell in window) {
                cells[cell] = 1
                for (support in cell+6 until 30 step 6) if (cells[support] == 0) cells[support] = 2
            }
            val drop = window.min()
            cells[drop] = 0
            val result = Arena.play(GameKind.ConnectFour,start.copy(cells = cells),drop%6)
            assertEquals(1,result.winner)
            assertTrue(result.ended)
        }
        val full = "122111211222122211121112121222".map { it.digitToInt() }
        val cells = full.toMutableList().apply { this[1] = 0 }
        val draw = Arena.play(GameKind.ConnectFour,start.copy(cells = cells,ply = 29),1)
        assertTrue(draw.ended)
        assertEquals(0,draw.winner)
        assertThrows(IllegalArgumentException::class.java) {
            Arena.play(GameKind.ConnectFour,start.copy(cells = full),0)
        }
    }

    @Test fun heroValidatesShieldEnergyDamageHealingCapsAndTurnLimit() {
        val game = GameKind.HeroDuel
        val start = Arena.initial(game)
        assertFalse(2 in Arena.legal(game,start))
        val guarded = Arena.play(game,start,1)
        assertFalse(1 in Arena.legal(game,guarded,1))
        val attacked = Arena.play(game,guarded,0)
        assertEquals(listOf(73,2,0,80,3,0),attacked.stats)
        val healed = Arena.play(game,attacked,2)
        assertEquals(80,healed.stats[0])
        assertEquals(1,healed.stats[1])
        assertFalse(3 in Arena.legal(game,healed,1))
        val powerGuard = start.copy(stats=listOf(80,2,0,55,2,1))
        assertEquals(listOf(80,0,0,43,2,0),Arena.play(game,powerGuard,3).stats)
        val lethal = Arena.play(game,start.copy(stats=listOf(80,2,0,10,2,0)),0)
        assertEquals(1,lethal.winner)
        assertEquals(0,lethal.stats[3])
        val limit = Arena.play(game,start.copy(stats=listOf(80,2,0,55,2,0),ply=15),1)
        assertEquals(1,limit.winner)
        assertEquals(0,Arena.play(game,start.copy(ply=15),1).winner)
    }

    @Test fun numberDuelRejectsOvershootAndBotWinsImmediately() {
        val game = GameKind.NumberDuel
        val s = ArenaState(stats = listOf(19))
        assertEquals(listOf(1,2),Arena.legal(game,s))
        assertEquals(2,Arena.bot(game,s))
        assertEquals(1,Arena.play(game,s,2).winner)
        assertThrows(IllegalArgumentException::class.java) { Arena.play(game,s,3) }
    }

    @Test fun dotsClaimsTwoBoxesAndNeverGrantsABonusTurn() {
        val game = GameKind.Dots
        val cells = MutableList(12) { 0 }.apply { for (i in listOf(0,1,2,3,6,8)) this[i] = 2 }
        val s = ArenaState(cells,listOf(0,0,0,0),6)
        val move = Arena.play(game,s,7)
        assertEquals(listOf(1,1,0,0),move.stats)
        assertEquals(2,move.turn)
        assertFalse(7 in Arena.legal(game,move))
        val draw = Arena.play(game,move.copy(cells=List(12){if(it==11) 0 else 1},stats=listOf(1,1,2,0),ply=11),11)
        assertTrue(draw.ended)
        assertEquals(0,draw.winner)
    }

    @Test fun mediumBotsOnlyChooseLegalActionsAndTerminate() {
        for (game in listOf(GameKind.ConnectFour,GameKind.HeroDuel,GameKind.NumberDuel,GameKind.Dots)) {
            repeat(20) { seed ->
                var s = Arena.initial(game)
                while (!s.ended && s.ply < 31) {
                    val action = Arena.bot(game,s,Random(seed+s.ply))!!
                    assertTrue(action in Arena.legal(game,s))
                    s = Arena.play(game,s,action)
                }
                assertTrue(s.ended)
                assertNull(Arena.bot(game,s))
            }
        }
    }

    @Test fun fleetSetupAndBotUseOnlyConfirmedShotHistory() {
        assertFalse(Fleet(listOf(3 to 4, 8 to 9)).valid)
        assertFalse(Fleet(listOf(0 to 1, 1 to 5)).valid)
        repeat(100) { assertTrue(Fleet.random(Random(it)).valid) }
        val setup = FleetPractice().place(0).place(1).place(4).place(5)
        assertTrue(setup.fleet.valid)
        val s = setup.confirm()
        assertNotNull(s.enemy)
        assertEquals(setOf(0,1,4,5),s.fleet.occupied)
        assertTrue(Fleet.botShot(setOf(0,1),setOf(0),Random(0)) == 4)
        assertNull(Fleet.botShot((0..15).toSet(),emptySet()))
        assertEquals(s.fire(2),s.fire(2).fire(2))
    }

    @Test fun istMidnightLeapAndQuarterBoundaries() {
        fun day(value: String) = TurnixCalendar.date(Instant.parse(value).toEpochMilli())
        assertEquals(LocalDate.of(2024,2,28),day("2024-02-28T18:29:59.999Z"))
        assertEquals(LocalDate.of(2024,2,29),day("2024-02-28T18:30:00Z"))
        assertEquals(LocalDate.of(2024,3,1),day("2024-02-29T18:30:00Z"))
        assertEquals("2026-Q4",TurnixCalendar.season(day("2026-12-31T18:29:59Z")))
        assertEquals("2027-Q1",TurnixCalendar.season(day("2026-12-31T18:30:00Z")))
        for (month in listOf(1,4,7,10)) {
            val date = LocalDate.of(2026,month,1)
            assertEquals(date,TurnixCalendar.seasonStart(date))
            val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
            assertEquals(monday,TurnixCalendar.window(date,MissionScope.Weekly).start)
            assertEquals(monday.plusDays(7),TurnixCalendar.window(date,MissionScope.Weekly).end)
        }
        assertEquals(LocalDate.of(2026,12,21),TurnixCalendar.window(LocalDate.of(2026,12,27),MissionScope.Weekly).start)
    }

    @Test fun checkinCycleAndMedalThresholds() {
        assertEquals(31,(1..7).sumOf { Checkin.reward(it) })
        assertEquals(1,Checkin.cycle(8))
        assertEquals(10,Checkin.reward(Checkin.cycle(14)))
        assertEquals(1,Checkin(18,13,13).next(20))
        assertEquals(14,Checkin(19,13,13).next(20))
        for (rank in Medal.entries) assertEquals(rank,Medal.from(rank.threshold))
        assertEquals(Medal.Diamond,Medal.from(9999))
    }
}
