package com.yet1other.bit.transport.radio

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.transport.AppRadioState
import com.yet1other.bit.transport.DefaultPowerProfiles
import com.yet1other.bit.transport.PowerProfile
import com.yet1other.bit.transport.RadioPower
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ScanLoopTest {

    /** The platform scanner as Android behaves: a start while a scan runs is refused and counts for nothing. */
    private class Platform(
        private val test: TestScope,
        refreshMs: Long? = ScanLoop.REFRESH_MS,
        windowMs: Long = ScanLoop.WINDOW_MS,
    ) {
        var scanning = false
        val starts = mutableListOf<Long>()
        val refused = mutableListOf<Long>()
        var stops = 0
        val conditions = DefaultPowerProfiles()

        /** The settings of the scan that runs, or ran last. */
        var settings: ScanSettings? = null

        val loop = ScanLoop(
            scope = test.backgroundScope,
            clock = MonotonicClock { test.currentTime },
            profile = conditions.current,
            startEngine = {
                settings = it
                if (scanning) refused += test.currentTime else starts += test.currentTime
                scanning = true
            },
            stopEngine = {
                if (scanning) stops++
                scanning = false
            },
            refreshMs = refreshMs,
            windowMs = windowMs,
        )

        fun at(timeMs: Long) {
            test.advanceTimeBy(timeMs - test.currentTime)
            test.runCurrent()
        }

        /** Three starts, at 0, 1 and 2 s: the limit of the unfiltered scan is used up until 30 s. */
        fun useUpTheLimit() = repeat(3) {
            at(it * 1_000L)
            loop.start()
            test.runCurrent()
        }
    }

    @Test
    fun theFourthUnfilteredStartIn30SecondsWaitsForTheExactEdge() = runTest {
        val p = Platform(this)
        p.useUpTheLimit()
        p.at(4_000)
        p.loop.start()

        p.at(29_999)
        assertEquals(listOf(0L, 1_000, 2_000), p.starts)
        assertTrue(p.scanning, "the old scan goes on while the restart waits")

        p.at(30_000)
        assertEquals(listOf(0L, 1_000, 2_000, 30_000), p.starts)
        assertEquals(emptyList(), p.refused, "each restart stops the running scan first")
    }

    @Test
    fun aStartAtTheEdgeOfTheWindowDoesNotWait() = runTest {
        val p = Platform(this)
        p.useUpTheLimit()
        p.at(30_000)

        p.loop.start()
        runCurrent()

        assertEquals(30_000L, p.starts.last())
    }

    @Test
    fun severalRequestsDuringOneDelayMakeOneStart() = runTest {
        val p = Platform(this)
        p.useUpTheLimit()
        for (t in 4_000L..20_000L step 2_000) {
            p.at(t)
            p.loop.start()
        }

        p.at(100_000)

        assertEquals(listOf(0L, 1_000, 2_000, 30_000), p.starts)
    }

    @Test
    fun stopCancelsADelayedStart() = runTest {
        val p = Platform(this)
        p.useUpTheLimit()
        p.at(4_000)
        p.loop.start()
        p.at(5_000)

        p.loop.stop()
        runCurrent()
        assertFalse(p.scanning)

        p.at(100_000)
        assertEquals(3, p.starts.size)
        assertFalse(p.scanning)
    }

    @Test
    fun theHistoryOutlivesStop() = runTest {
        val p = Platform(this)
        p.useUpTheLimit()
        p.at(4_000)
        p.loop.stop()
        p.at(5_000)

        p.loop.start()

        p.at(29_999)
        assertFalse(p.scanning)
        p.at(30_000)
        assertTrue(p.scanning)
    }

    @Test
    fun aStartRightAfterAStopLeavesTheScanRunning() = runTest {
        val p = Platform(this)
        p.loop.start()
        p.at(10_000)

        p.loop.stop()
        p.loop.start()
        p.at(11_000)

        assertTrue(p.scanning)
        assertEquals(listOf(0L, 10_000), p.starts)
    }

    @Test
    fun aStopRightAfterAStartWaitsUntilAndroidRegisteredTheScan() = runTest {
        val p = Platform(this)
        p.loop.start()
        runCurrent()

        p.loop.stop()
        p.at(499)
        assertTrue(p.scanning)
        p.at(500)
        assertFalse(p.scanning)
    }

    @Test
    fun aRunningScanIsRefreshedBeforeAndroidMakesItOpportunistic() = runTest {
        val p = Platform(this)
        p.loop.start()

        p.at(60 * 60_000)

        assertEquals(3, p.starts.size)
        assertTrue(p.starts.zipWithNext { a, b -> b - a }.all { it < 30 * 60_000 })
        assertEquals(emptyList(), p.refused)
    }

    @Test
    fun theRefreshOfTheUnfilteredScanKeepsItsGap() = runTest {
        // Android stops and registers a scan asynchronously, so the two are kept apart.
        val p = Platform(this)
        p.loop.start()
        val at = ScanLoop.SETTLE_MS + ScanLoop.REFRESH_MS
        p.at(at)
        assertFalse(p.scanning)
        p.at(at + ScanLoop.SETTLE_MS - 1)
        assertFalse(p.scanning)
        p.at(at + ScanLoop.SETTLE_MS)
        assertTrue(p.scanning)
        assertEquals(listOf(0L, at + ScanLoop.SETTLE_MS), p.starts)
    }

    @Test
    fun withoutARefreshTheScanIsNeverTouched() = runTest {
        val p = Platform(this, refreshMs = null)
        p.loop.start()

        p.at(24 * 60 * 60_000)

        assertEquals(listOf(0L), p.starts)
        assertEquals(0, p.stops, "no moment without a scan in which iOS could suspend the app")
        assertTrue(p.scanning)
    }

    @Test
    fun tenRestartsInARowStayUnderTheLimitAndTheOldScanRunsOn() = runTest {
        val p = Platform(this, refreshMs = null)
        p.loop.start()
        for (i in 1..10) {
            p.at(i * 1_000L)
            p.loop.restart()
            runCurrent()
            assertTrue(p.scanning, "no scan after restart $i")
        }

        p.at(29_999)
        assertEquals(listOf(0L, 1_000, 2_000), p.starts)
        assertTrue(p.scanning)
        p.at(60_000)
        assertEquals(listOf(0L, 1_000, 2_000, 30_000), p.starts, "the waiting restarts are one")
    }

    @Test
    fun aRestartWithoutAWantedScanStartsNothing() = runTest {
        val p = Platform(this)
        p.loop.restart()
        p.at(1_000)
        p.loop.start()
        p.at(2_000)
        p.loop.stop()
        p.at(3_000)

        p.loop.restart()
        p.at(60_000)

        assertEquals(listOf(1_000L), p.starts)
        assertFalse(p.scanning)
    }

    // --- the profile (ADR-041) ------------------------------------------------------------------------------

    @Test
    fun withoutAnUpdateTheScanIsTheForegroundScan() = runTest {
        val p = Platform(this)
        p.loop.start()
        runCurrent()
        assertEquals(ScanSettings(platformFilter = false, RadioPower.LowLatency), p.settings)
    }

    @Test
    fun theBackgroundScanIsFilteredAndTheScreenDoesNotRestartIt() = runTest {
        val p = Platform(this)
        p.loop.start()
        p.at(10_000)

        p.conditions.update(AppRadioState.BackgroundScreenOn)
        runCurrent()
        assertEquals(ScanSettings(platformFilter = true, RadioPower.LowPower), p.settings)
        for (i in 1..20) {
            p.at(10_000L + i * 1_000)
            p.conditions.update(if (i % 2 == 0) AppRadioState.BackgroundScreenOn else AppRadioState.BackgroundScreenOff)
        }
        runCurrent()
        assertEquals(listOf(0L, 10_000), p.starts)

        p.conditions.update(AppRadioState.Foreground)
        p.at(40_000)
        assertEquals(ScanSettings(platformFilter = false, RadioPower.LowLatency), p.settings)
        assertEquals(emptyList(), p.refused)
    }

    @Test
    fun twentySwitchesIn30SecondsStayUnderTheLimitAndTheNewestStateWins() = runTest {
        val p = Platform(this)
        p.loop.start()
        for (i in 1..21) {
            p.at(i * 1_400L)
            p.conditions.update(if (i % 2 == 0) AppRadioState.Foreground else AppRadioState.BackgroundScreenOff)
            runCurrent()
            assertTrue(p.scanning, "no scan after switch $i")
        }

        assertEquals(4, p.starts.size, "${p.starts}")
        p.at(60_000)
        assertTrue(p.starts.windowed(5).all { it.last() - it.first() >= 30_000 }, "${p.starts}")
        assertEquals(PowerProfile.BACKGROUND.scanSettings, p.settings)
    }

    @Test
    fun aSwitchTakenBackWhileItWaitsNeedsNoRestart() = runTest {
        val p = Platform(this)
        p.useUpTheLimit()
        p.at(4_000)
        p.conditions.update(AppRadioState.BackgroundScreenOff)
        p.at(6_000)
        p.conditions.update(AppRadioState.Foreground)
        p.at(8_000)
        assertEquals(PowerProfile.BACKGROUND.scanSettings, p.settings, "the way back waits, with the filtered scan running")
        p.conditions.update(AppRadioState.BackgroundScreenOff)

        p.at(100_000)

        assertEquals(listOf(0L, 1_000, 2_000, 4_000), p.starts)
        assertTrue(p.scanning)
    }

    @Test
    fun theChangeToTheBackgroundNeverWaitsForTheLimit() = runTest {
        // Waiting, the unfiltered scan would stay with the screen off, where Android suspends it and the CPU may sleep.
        val random = kotlin.random.Random(7)
        repeat(200) {
            val p = Platform(this)
            val from = currentTime
            repeat(12) {
                p.at(currentTime + random.nextLong(6_000))
                when (random.nextInt(4)) {
                    0 -> p.conditions.update(AppRadioState.Foreground)
                    1 -> { p.loop.stop(); p.loop.start() }
                    2 -> p.loop.restart()
                    else -> p.loop.start()
                }
            }
            p.loop.start()
            p.at(currentTime + random.nextLong(2_000))
            val unfilteredRuns = p.scanning && p.settings?.platformFilter == false
            p.conditions.update(AppRadioState.BackgroundScreenOff)
            p.at(currentTime + ScanLoop.SETTLE_MS)
            if (unfilteredRuns) assertEquals(PowerProfile.BACKGROUND.scanSettings, p.settings, "${p.starts.map { it - from }}")
            assertTrue(p.starts.windowed(5).all { it.last() - it.first() >= 30_000 }, "${p.starts}")
            p.loop.stop()
        }
    }

    @Test
    fun aShortWindowEndsTheWaitWithinAWakeOfIos() = runTest {
        val p = Platform(this, refreshMs = null, windowMs = ScanLoop.IOS_WINDOW_MS)
        p.loop.start()
        for (i in 1..20) {
            p.at(i * 1_000L)
            p.loop.restart()
            runCurrent()
            assertTrue(p.scanning)
        }
        val asked = currentTime
        p.at(60_000)
        assertTrue(p.starts.last() - asked in 0..ScanLoop.IOS_WINDOW_MS, "${p.starts}")
        assertTrue(p.starts.windowed(4).all { it.last() - it.first() >= ScanLoop.IOS_WINDOW_MS }, "${p.starts}")
    }

    @Test
    fun theStateChangedWhileTheScanWasStoppedCountsAtTheNextStart() = runTest {
        val p = Platform(this)
        p.conditions.update(AppRadioState.BackgroundScreenOff)
        p.at(1_000)
        assertFalse(p.scanning, "a state alone starts no scan")

        p.loop.start()
        runCurrent()

        assertEquals(listOf(1_000L), p.starts)
        assertEquals(PowerProfile.BACKGROUND.scanSettings, p.settings)
    }

    @Test
    fun theRefreshOfAFilteredScanLeavesNoGap() = runTest {
        val p = Platform(this)
        p.conditions.update(AppRadioState.BackgroundScreenOff)
        p.loop.start()
        p.at(ScanLoop.SETTLE_MS + ScanLoop.REFRESH_MS)

        assertEquals(listOf(0L, ScanLoop.SETTLE_MS + ScanLoop.REFRESH_MS), p.starts)
        assertTrue(p.scanning)
        assertEquals(emptyList(), p.refused)
    }

    @Test
    fun nothingStartsAfterAStopWheneverItComes() = runTest {
        // While the scan runs, inside the gap of the refresh, right after its start, and while a restart waits.
        val refresh = ScanLoop.SETTLE_MS + ScanLoop.REFRESH_MS
        for (stopAt in listOf(100L, 10_000, refresh - 1, refresh, refresh + 250, refresh + 499, refresh + 500, refresh + 501, refresh + 5_000)) {
            for (state in listOf(AppRadioState.Foreground, AppRadioState.BackgroundScreenOff)) {
                val p = Platform(this)
                val from = currentTime
                p.conditions.update(state)
                p.loop.start()
                p.at(from + stopAt)
                if (stopAt == refresh + 5_000) repeat(6) { p.loop.restart(); runCurrent(); p.at(currentTime + 600) }

                p.loop.stop()
                p.at(currentTime + 2 * ScanLoop.SETTLE_MS)
                val starts = p.starts.size
                assertFalse(p.scanning, "$state, stopped at $stopAt")

                // What still asks after a stop: a lost link (iOS), the app's state, and time.
                p.loop.restart()
                p.conditions.update(AppRadioState.BackgroundScreenOn)
                p.at(currentTime + 60_000)
                p.conditions.update(AppRadioState.Foreground)
                p.at(currentTime + 3 * ScanLoop.REFRESH_MS)
                assertEquals(starts, p.starts.size, "$state, stopped at $stopAt")
                assertFalse(p.scanning)
            }
        }
    }
}
