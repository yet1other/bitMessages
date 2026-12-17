package com.yet1other.bit.transport.radio

import com.yet1other.bit.common.state.MonotonicClock

/**
 * Turns advertisements into radio events: [RadioEvent.Discovered] at most once per [THROTTLE_MS] and device, and,
 * before that throttle, [RadioEvent.Advertised] for the first one of a device since its last link loss.
 * Not thread-safe.
 */
internal class Sightings(private val clock: MonotonicClock) {
    private val discoveredAt = HashMap<RadioDeviceRef.Remote, Long>()
    private val seenSinceLoss = HashSet<RadioDeviceRef.Remote>()

    fun onAdvertisement(ref: RadioDeviceRef.Remote): List<RadioEvent> = buildList {
        val now = clock.nowMs()
        if (seenSinceLoss.add(ref)) add(RadioEvent.Advertised(ref, now))
        val last = discoveredAt[ref]
        if (last == null || now - last >= THROTTLE_MS) {
            discoveredAt[ref] = now
            add(RadioEvent.Discovered(ref))
        }
    }

    /** Also after a failed connect. A lost session does not say which device it was, so any may be the first again. */
    fun onLinkLost(ref: RadioDeviceRef) {
        when (ref) {
            is RadioDeviceRef.Remote -> seenSinceLoss.remove(ref)
            is RadioDeviceRef.Session -> seenSinceLoss.clear()
        }
    }

    /**
     * For a platform that reports a device once per scan: the first report of the new scan passes the throttle, as
     * no second one follows it.
     */
    fun onFreshScan() = discoveredAt.clear()

    fun onAdapterChanged() = seenSinceLoss.clear()

    companion object {
        const val THROTTLE_MS = 2_000L
    }
}
