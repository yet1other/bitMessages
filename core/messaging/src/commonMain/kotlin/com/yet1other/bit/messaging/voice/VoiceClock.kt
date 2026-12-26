package com.yet1other.bit.messaging.voice

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.WallClock
import kotlin.concurrent.Volatile

/**
 * Now for the 72 h of a text or a voice note ([VoiceParts.PERIOD_MS]): the wall clock with its jumps taken out. A jump is the wall
 * clock moving more than [JUMP_MS] further, or back, than the monotonic clock between two looks: the user or the
 * network set it. A jump forward is subtracted from now from then on, so it fails no note and breaks none; a jump back
 * takes off what jumps forward added, never more (a clock set back only makes notes wait longer).
 *
 * Only jumps made while the process lives, the mesh on or off: a new process starts with none, and takes a jump made while the app was closed
 * as time that passed. The monotonic clock does not count deep sleep on Android, so [JUMP_MS] is a day: a phone
 * asleep longer with the app alive reads as a jump, and its notes fail that much later, never earlier. Notes sent or
 * received after a jump carry the clock that was set, so they too fail later, never earlier.
 *
 * Any thread may call [nowMs]: each look replaces one value, and two looks at once agree on the jump.
 */
internal class VoiceClock(private val wall: WallClock, private val clock: MonotonicClock) {

    private class Look(val wallMs: Long, val tickMs: Long, val skewMs: Long)

    @Volatile
    private var last = Look(wall.nowEpochMs(), clock.nowMs(), skewMs = 0)

    /** Wall time with the jumps since the process started taken out. */
    fun nowMs(): Long {
        val before = last
        val wallMs = wall.nowEpochMs()
        val tickMs = clock.nowMs()
        val off = (wallMs - before.wallMs) - (tickMs - before.tickMs)
        val skewMs = if (off > JUMP_MS || off < -JUMP_MS) maxOf(0L, before.skewMs + off) else before.skewMs
        last = Look(wallMs, tickMs, skewMs)
        return wallMs - skewMs
    }

    companion object {
        /** How far the wall clock may run ahead of, or behind, the monotonic clock between two looks before it is a jump. */
        const val JUMP_MS = 24 * 60 * 60_000L
    }
}
