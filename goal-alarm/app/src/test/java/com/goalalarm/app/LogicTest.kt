package com.goalalarm.app

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, zone)

    @Test fun defaultSlots() = assertEquals(listOf(8, 11, 14, 17, 20), Schedule().slots().map { it / 60 })
    @Test fun nextSlot() {
        assertEquals(at(21, 11), Schedule().nextAfter(at(21, 8)))
        assertEquals(at(21, 8), Schedule().nextAfter(at(21, 7, 59)))
        assertEquals(at(22, 8), Schedule().nextAfter(at(21, 20)))
    }
    @Test fun overnightWindow() {
        val s = Schedule(20 * 60, 2 * 60, 180)
        assertEquals(at(22, 2), s.nextAfter(at(21, 23)))
        assertEquals(at(22, 2), s.nextAfter(at(22, 1)))
        assertEquals(at(22, 20), s.nextAfter(at(22, 2)))
    }
    @Test fun fullDayWindowHasNoDuplicate() = assertEquals(8, Schedule(480, 480, 180).slots().size)

    @Test fun matching() {
        assertTrue(GoalText.matches("i run a 20k month STUDIO", "I run a \$20k/month studio."))
        assertTrue(GoalText.matches("Im a pro", "I\u2019m a pro"))
        assertFalse(GoalText.matches("I run a studio", "I run a big studio"))
        assertFalse(GoalText.matches("मेरा घर है", "मेरी घर है"))
        assertFalse(GoalText.isValid("... !!! ???"))
        assertTrue(GoalText.isValid("I am rich"))
    }
    @Test fun pasteDetection() {
        assertTrue(GoalText.isPaste("", "I run a studio"))
        assertFalse(GoalText.isPaste("I run", "I run a"))
        assertFalse(GoalText.isPaste("I ", "I successfully "))
        assertFalse(GoalText.isPaste("I run a", ""))
    }

    private fun SessionMachine.type(from: Long, secs: Int): Long {
        var t = from
        repeat(secs) { t += 1000; input(t); tick(t, false) }
        return t
    }
    @Test fun okWorksOnlyAfterTheChosenCount() {
        for (target in listOf(1, 3, 5)) {
            val m = SessionMachine("g", target, 0, false, 0); m.start(0)
            repeat(target - 1) { m.rep(1) }
            m.confirm(); assertEquals(Phase.TYPING, m.phase)
            m.rep(1); assertEquals(Phase.TYPING, m.phase)
            m.confirm(); assertEquals(Phase.COMPLETED, m.phase)
        }
    }
    @Test fun leavingOrIdlingAfterTypingDoesNotRingAgain() {
        fun typed() = SessionMachine("g", 1, 0, false, 0).apply { start(0); rep(0) }
        assertEquals(Phase.COMPLETED, typed().apply { leave(1) }.phase)
        assertEquals(Phase.COMPLETED, typed().apply { tick(20_000, false) }.phase)
    }
    @Test fun idleAndLeavingRingAgainButKeepProgress() {
        val m = SessionMachine("g", 3, 0, false, 0); m.start(0); m.rep(0)
        var t = m.type(0, 10)
        repeat(20) { t += 1000; m.tick(t, false) }
        assertEquals(Phase.RINGING, m.phase); assertEquals(1, m.reps)
        m.start(t); m.leave(t); assertEquals(Phase.RINGING, m.phase)
    }
    @Test fun ignoredRetriesOnceThenMissed() {
        fun ignored(attempt: Int, test: Boolean) =
            SessionMachine("g", 3, attempt, test, 0).apply { tick(300_000, false) }.phase
        assertEquals(Phase.RETRY_LATER, ignored(0, false))
        assertEquals(Phase.MISSED, ignored(1, false))
        assertEquals(Phase.MISSED, ignored(0, true))
    }
    @Test fun callFreezesTimers() {
        val m = SessionMachine("g", 3, 0, false, 0)
        m.tick(600_000, true); assertEquals(Phase.RINGING, m.phase)
        m.tick(899_000, false); assertEquals(Phase.RINGING, m.phase)
        m.tick(900_000, false); assertEquals(Phase.RETRY_LATER, m.phase)
    }
    @Test fun streaks() {
        fun ms(d: Int) = at(d, 9).toInstant().toEpochMilli()
        val today = LocalDate.of(2026, 12, 21)
        assertEquals(3, streak(listOf(ms(21), ms(20), ms(19), ms(17)), today, zone))
        assertEquals(1, streak(listOf(ms(20)), today, zone))
        assertEquals(0, streak(listOf(ms(19)), today, zone))
    }
}
