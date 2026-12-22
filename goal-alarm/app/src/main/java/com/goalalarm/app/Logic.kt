package com.goalalarm.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Daily alarm slots. An end at or before the start means the window crosses midnight. */
data class Schedule(val startMin: Int = 8 * 60, val endMin: Int = 20 * 60, val intervalMin: Int = 180) {
    fun slots(): List<Int> {
        val end = if (endMin <= startMin) endMin + 1440 else endMin
        // A full-day window would otherwise place two alarms at the same clock time.
        return (startMin..end step intervalMin).filter { it - startMin < 1440 }
    }

    fun nextAfter(now: ZonedDateTime): ZonedDateTime =
        (-1L..2L).flatMap { d ->
            slots().map { m ->
                now.toLocalDate().plusDays(d + m / 1440)
                    .atTime(m % 1440 / 60, m % 60).atZone(now.zone)
            }
        }.filter { it.isAfter(now) }.minBy { it.toInstant() }
}

object GoalText {
    const val MIN_WORDS = 3
    const val MAX_CHARS = 120

    /** Ignores case, punctuation and spacing. Keeps combining marks so scripts like Hindi work. */
    fun normalize(s: String): String {
        val out = StringBuilder()
        for (c in s.lowercase()) {
            val mark = c.category == CharCategory.NON_SPACING_MARK ||
                c.category == CharCategory.COMBINING_SPACING_MARK
            when {
                c.isLetterOrDigit() || mark -> out.append(c)
                c == '\'' || c == '\u2019' || c == '\u200d' || c == '\u200c' -> Unit
                else -> out.append(' ')
            }
        }
        return words(out.toString()).joinToString(" ")
    }

    fun isValid(goal: String) = words(normalize(goal)).size >= MIN_WORDS && goal.length <= MAX_CHARS

    fun matches(typed: String, goal: String) = normalize(typed) == normalize(goal)

    /** True when one edit inserted several words, which is a paste and not typing or swiping. */
    fun isPaste(old: String, new: String): Boolean {
        val prefix = old.commonPrefixWith(new).length
        val suffix = old.drop(prefix).commonSuffixWith(new.drop(prefix)).length
        return words(new.substring(prefix, new.length - suffix)).size > 1
    }

    private fun words(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
}

enum class Phase(val finished: Boolean = false) {
    RINGING, TYPING, RETRY_LATER(true), COMPLETED(true), MISSED(true), SKIPPED(true)
}

/** The shutoff rules. Times are monotonic milliseconds supplied by the caller. */
class SessionMachine(val goal: String, val target: Int, val attempt: Int, val isTest: Boolean, now: Long) {
    var phase = Phase.RINGING; private set
    var reps = 0; private set

    /** Typed enough times. OK turns the alarm off, and so does walking away. */
    val typed get() = reps >= target
    var inCall = false; private set
    private var ringSince = now
    private var lastInput = now
    private var lastTick = now

    fun start(now: Long) {
        if (phase != Phase.RINGING) return
        phase = Phase.TYPING
        lastInput = now
        lastTick = now
    }

    fun input(now: Long) { if (phase == Phase.TYPING) lastInput = now }

    fun rep(now: Long) {
        if (phase != Phase.TYPING || typed) return
        reps++
        lastInput = now
    }

    fun confirm() { if (phase == Phase.TYPING && typed) phase = Phase.COMPLETED }

    fun leave(now: Long) { if (phase == Phase.TYPING) stopTyping(now) }

    fun skip() { if (!phase.finished) phase = Phase.SKIPPED }

    fun tick(now: Long, callActive: Boolean) {
        val dt = now - lastTick
        lastTick = now
        inCall = callActive
        if (phase.finished) return
        if (callActive) { // Freeze every timer during a phone call.
            ringSince += dt
            lastInput += dt
            return
        }
        if (phase == Phase.RINGING) {
            if (now - ringSince >= RING_MS) {
                phase = if (attempt == 0 && !isTest) Phase.RETRY_LATER else Phase.MISSED
            }
        } else if (now - lastInput >= IDLE_MS) {
            stopTyping(now)
        }
    }

    private fun stopTyping(now: Long) {
        if (typed) return confirm()
        phase = Phase.RINGING
        ringSince = now
    }

    companion object {
        const val IDLE_MS = 20_000L
        const val RING_MS = 5 * 60_000L
        const val RETRY_MS = 10 * 60_000L
        const val DEFAULT_REPS = 3
        const val MAX_REPS = 20
    }
}

/** Consecutive days with a completed session. Today only counts once it has one. */
fun streak(completedAt: List<Long>, today: LocalDate, zone: ZoneId): Int {
    val days = completedAt.map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }.toSet()
    var day = if (today in days) today else today.minusDays(1)
    var n = 0
    while (day in days) { n++; day = day.minusDays(1) }
    return n
}
