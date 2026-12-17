package com.yet1other.bit.transport.radio

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.transport.PowerProfile
import com.yet1other.bit.transport.RadioPower
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What of a [PowerProfile] the platform scan takes; only a change of these restarts it. */
internal data class ScanSettings(val platformFilter: Boolean, val power: RadioPower)

internal val PowerProfile.scanSettings get() = ScanSettings(platformScanFilter, scanPower)

/**
 * The only place that starts and stops the platform scan, so both happen in the order they were asked for and
 * every start counts against one limit.
 *
 * Android silently ignores the 6th scan start of an app in 30 s: the scan then finds nothing. We start at most
 * [MAX_STARTS] times in any [windowMs]; a start over the limit waits, it is not lost. The newest request wins:
 * requests that come while a start waits add no second start, and [stop] cancels it.
 *
 * The last of these starts is only for a filtered scan. Android suspends an unfiltered one when the screen goes off, and
 * then the CPU may sleep through the wait: so whenever an unfiltered scan runs, the change to the filtered one need not wait.
 *
 * A running scan is refreshed every [refreshMs], because Android makes an unfiltered scan "opportunistic"
 * after 30 min: it then sees nothing unless another app scans (device run 2026-12-01: no reconnect for 400 s).
 * Null: no refresh. iOS has no such rule, and its refresh would stop the scan [SETTLE_MS] before it starts it again:
 * an app suspended in between has no scan and nothing that wakes it (ADR-041).
 *
 * The scan follows [profile]: other [ScanSettings] restart it, under the same limit. A change that is taken back while
 * its restart waits needs none.
 *
 * [startEngine] and [stopEngine] must not throw.
 */
internal class ScanLoop(
    scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val profile: StateFlow<PowerProfile>,
    private val startEngine: suspend (ScanSettings) -> Unit,
    private val stopEngine: suspend () -> Unit,
    private val refreshMs: Long? = REFRESH_MS,
    /** [WINDOW_MS] is Android's rule. iOS names none, and there a wait must end before the app is suspended again. */
    private val windowMs: Long = WINDOW_MS,
) {
    private data class Request(val scan: Boolean, val number: Int)

    private val requests = MutableStateFlow(Request(scan = false, number = 0))

    /** Times of the last [MAX_STARTS] starts. They outlive every [start] and [stop]. */
    private val starts = ArrayDeque<Long>()

    init {
        scope.launch { run() }
    }

    /** Always a fresh scan: after Bluetooth off and on the platform scan is gone (device run 2026-12-01). */
    fun start() = requests.update { Request(scan = true, it.number + 1) }

    fun stop() = requests.update { Request(scan = false, it.number + 1) }

    /** A fresh scan, only if one is wanted: after [stop], or before the first [start], it does nothing. */
    fun restart() = requests.update { if (it.scan) it.copy(number = it.number + 1) else it }

    private suspend fun run() {
        var served = requests.value
        var running: ScanSettings? = null // the settings of the platform scan that runs now
        while (true) {
            val request = requests.value
            val wanted = profile.value.scanSettings
            if (!request.scan) {
                if (request != served) stopEngine()
                served = request
                running = null
                awaitChange(request, wanted)
                continue
            }
            if (request == served && wanted == running) {
                val unchanged = if (refreshMs == null) {
                    awaitChange(request, wanted)
                    false
                } else {
                    withTimeoutOrNull(refreshMs) { awaitChange(request, wanted) } == null
                }
                if (unchanged) {
                    // The unfiltered scan keeps the gap it always had. A filtered one runs with the screen off, where
                    // the CPU may sleep inside the gap and leave no scan: the start below swaps it at once.
                    if (!wanted.platformFilter) {
                        stopEngine()
                        delay(SETTLE_MS)
                    }
                    running = null
                }
                continue
            }
            // While a restart waits, the scan that runs now goes on. Settings that go back in time need no restart.
            val waitMs = startAllowedInMs(wanted)
            if (waitMs > 0) {
                withTimeoutOrNull(waitMs) { awaitChange(request, wanted) }
                continue
            }
            // Android refuses to start a scan that still runs ("already started") and keeps the old one.
            stopEngine()
            startEngine(wanted)
            served = request
            running = wanted
            if (starts.size == MAX_STARTS) starts.removeFirst()
            starts.addLast(clock.nowMs())
            // Android registers a scan asynchronously; a stop before that does not reach it, and it runs on.
            delay(SETTLE_MS)
        }
    }

    private suspend fun awaitChange(request: Request, settings: ScanSettings) {
        combine(requests, profile) { r, p -> r != request || p.scanSettings != settings }.first { it }
    }

    private fun startAllowedInMs(wanted: ScanSettings): Long {
        val allowed = if (wanted.platformFilter) MAX_STARTS else MAX_STARTS - 1
        val oldest = starts.getOrNull(starts.size - allowed) ?: return 0
        return (oldest + windowMs - clock.nowMs()).coerceAtLeast(0)
    }

    companion object {
        const val MAX_STARTS = 4
        const val WINDOW_MS = 30_000L

        /** iOS: an app woken in the background has about 10 s. */
        const val IOS_WINDOW_MS = 6_000L
        const val REFRESH_MS = 25 * 60_000L
        const val SETTLE_MS = 500L
    }
}
