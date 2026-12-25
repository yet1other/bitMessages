package com.yet1other.bit.transport.ble

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.transport.AppRadioState
import com.yet1other.bit.transport.Channel
import com.yet1other.bit.transport.DefaultPowerProfiles
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.frame.ControlFrame
import com.yet1other.bit.transport.frame.Segments
import com.yet1other.bit.transport.link.DefaultLinkManager
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.RadioEvent
import com.yet1other.bit.transport.radio.ScanLoop
import dev.bluefalcon.core.CharacteristicNotification
import dev.bluefalcon.core.ScanConfig
import dev.bluefalcon.core.ScanMode
import dev.bluefalcon.core.ServiceFilter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The scan of an app in the background (ADR-041), over the Blue Falcon model of [FakeEngine]. */
@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundScanTest {

    // --- iOS: a device is reported once per scan ----------------------------------------------------------

    @Test
    fun aNeighborThatLeftAndCameBackIsFoundAgain() = runTest {
        val iphone = BackgroundIphone(this)
        advanceTimeBy(5_000)
        assertEquals(1, iphone.links.links.value.size, "the first link")

        iphone.engine.killApp()
        advanceTimeBy(90_000) // longer than a sighting counts (LinkTimeouts.NOT_SEEN_MS)
        assertEquals(0, iphone.links.links.value.size)
        iphone.engine.appRunning = true
        advanceTimeBy(5_000)

        // Before: the scan that had reported the neighbor once never reported it again.
        assertEquals(1, iphone.links.links.value.size, "the neighbor was not found again")
    }

    @Test
    fun aLongLinkThatDropsIsFoundAgain() = runTest {
        val iphone = BackgroundIphone(this)
        iphone.remoteKeepsAlive(this)
        advanceTimeBy(10 * 60_000)
        assertEquals(1, iphone.links.links.value.size, "the link lives for 10 min")
        assertEquals(1, iphone.engine.scans.size, "and the scan is left alone")

        iphone.engine.disconnect(iphone.engine.peripherals.value.first())
        advanceTimeBy(5_000)

        // Before: the only sighting was 10 min old, so the backoff ended without a reconnect.
        assertEquals(1, iphone.links.links.value.size, "the neighbor was not found again")
    }

    @Test
    fun theReportOfAFreshScanPassesTheSightingThrottle() = runTest {
        val clock = MonotonicClock { currentTime }
        val engine = FakeEngine(backgroundScope, clock::nowMs).apply { appRunning = true; reportsOncePerScan = true }
        val radio = BlueFalconRadio(engine, FakeServer(), backgroundScope, engineDiscoversOnConnect = true, clock = clock, reportsOncePerScan = true)
        val sightings = ArrayList<Long>()
        backgroundScope.launch { radio.events.collect { if (it is RadioEvent.Discovered) sightings += currentTime } }
        runCurrent()
        // The device set's first member counts as a sighting too: wait until its throttle is over.
        advanceTimeBy(3_000)
        sightings.clear()
        engine.advertise()
        radio.startScan()
        advanceTimeBy(100)
        radio.connect(RadioDeviceRef.Remote(FakeEngine.REMOTE))
        advanceTimeBy(900)
        engine.disconnect(engine.peripherals.value.first())
        advanceTimeBy(10_000)

        // Before: the second report came inside the 2 s throttle, and no third one follows it.
        assertEquals(2, sightings.size, "$sightings")
    }

    @Test
    fun aFlappingLinkStaysUnderTheScanLimit() = runTest {
        val iphone = BackgroundIphone(this)
        repeat(60) {
            advanceTimeBy(1_000)
            iphone.engine.disconnect(iphone.engine.peripherals.value.first())
        }

        val starts = iphone.engine.scans.map { it.first }
        assertTrue(starts.size > 4, "$starts")
        assertTrue(starts.windowed(5).all { it.last() - it.first() >= ScanLoop.IOS_WINDOW_MS }, "$starts")
        assertTrue(iphone.engine.isScanning)
    }

    @Test
    fun aLinkThatDropsOftenGetsItsFreshScanBeforeIosSuspendsTheAppAgain() = runTest {
        val iphone = BackgroundIphone(this)
        var lost = 0L
        repeat(4) {
            advanceTimeBy(4_000)
            iphone.engine.disconnect(iphone.engine.peripherals.value.first())
            assertTrue(iphone.engine.connections.last().second == currentTime, "there was a link to lose")
            lost = currentTime
        }
        advanceTimeBy(9_000) // about what one wake gives
        assertTrue(iphone.engine.scans.any { it.first >= lost }, "none since $lost: ${iphone.engine.scans.map { it.first }}")
    }

    @Test
    fun aFailedConnectGetsAFreshScan() = runTest {
        val engine = FakeEngine(backgroundScope) { currentTime }
        val radio = BlueFalconRadio(engine, FakeServer(), backgroundScope, engineDiscoversOnConnect = true, clock = { currentTime }, reportsOncePerScan = true)
        val failed = ArrayList<RadioEvent>()
        backgroundScope.launch { radio.events.collect { if (it is RadioEvent.GattFailed) failed += it } }
        radio.startScan()
        advanceTimeBy(1_000)
        radio.connect(RadioDeviceRef.Remote("gone")) // reported once, then out of reach
        advanceTimeBy(1_000)
        assertEquals(1, failed.size)
        assertEquals(2, engine.scans.size, "this scan never reports it again")
    }

    @Test
    fun theLossReachesTheLinkManagerBeforeTheFreshScan() = runTest {
        // Otherwise the report of the new scan can come while the link manager still holds the old link, and is dropped.
        val engine = FakeEngine(backgroundScope) { currentTime }
        val radio = BlueFalconRadio(engine, FakeServer(), backgroundScope, engineDiscoversOnConnect = true, clock = { currentTime }, reportsOncePerScan = true)
        radio.startScan()
        runCurrent()
        repeat(2_000) { radio.connect(RadioDeviceRef.Remote("gone")) } // nobody reads the events: the buffer is full
        advanceTimeBy(60_000)
        val before = engine.scans.size
        advanceTimeBy(60_000)
        assertEquals(before, engine.scans.size)
        radio.connect(RadioDeviceRef.Remote("gone"))
        advanceTimeBy(60_000)
        assertEquals(before, engine.scans.size, "the link manager cannot know yet")
        backgroundScope.launch { radio.events.collect { } }
        advanceTimeBy(60_000)
        assertTrue(engine.scans.size > before)
    }

    @Test
    fun aStoppedMeshNeitherScansNorConnectsAgain() = runTest {
        // Stopped with a link up, and while the fresh scan after a lost link waits for the limit.
        for (losses in listOf(0, 5)) {
            val iphone = BackgroundIphone(this)
            advanceTimeBy(5_000)
            repeat(losses) {
                iphone.engine.disconnect(iphone.engine.peripherals.value.first())
                advanceTimeBy(1_100)
            }
            iphone.links.stop()
            advanceTimeBy(2_000)
            assertEquals(emptyMap(), iphone.links.state.value.links)
            val scans = iphone.engine.scans.size
            val connections = iphone.engine.connections.size

            // The neighbor is still there and advertises.
            advanceTimeBy(60 * 60_000)

            assertEquals(false, iphone.engine.isScanning)
            assertEquals(scans, iphone.engine.scans.size, "after $losses lost links")
            assertEquals(connections, iphone.engine.connections.size)
            assertTrue(iphone.engine.connections.all { it.second != null }, "${iphone.engine.connections}")
        }
    }

    // --- Android: the profile reaches the engine ----------------------------------------------------------

    @Test
    fun theBackgroundProfileReachesTheScanAndLeavesAdvertisingAlone() = runTest {
        val clock = MonotonicClock { currentTime }
        val engine = FakeEngine(backgroundScope, clock::nowMs)
        val server = FakeServer()
        val profiles = DefaultPowerProfiles()
        val radio = BlueFalconRadio(engine, server, backgroundScope, engineDiscoversOnConnect = true, clock = clock, profiles = profiles)
        radio.startAdvertising()
        radio.startScan()
        advanceTimeBy(1_000)
        profiles.update(AppRadioState.BackgroundScreenOff)
        advanceTimeBy(1_000)
        profiles.update(AppRadioState.Foreground)
        advanceTimeBy(1_000)

        val foreground = ScanConfig(allowDuplicates = true) // the scan before ADR-041
        val background = ScanConfig(mode = ScanMode.LowPower, allowDuplicates = true, platformServiceFilter = true)
        assertEquals(listOf(foreground, background, foreground), engine.scans.map { it.second })
        assertTrue(engine.filters.all { it == listOf(ServiceFilter(GattProfile.SERVICE)) }, "${engine.filters}")
        assertEquals(1 to 0, server.starts to server.stops, "advertising never stops")
    }

    /** A central whose platform reports each device once per scan, under a link manager, near [FakeEngine.REMOTE]. */
    private class BackgroundIphone(test: TestScope) {
        private val clock = MonotonicClock { test.currentTime }
        val engine = FakeEngine(test.backgroundScope, clock::nowMs).apply {
            appRunning = true
            reportsOncePerScan = true
            val hello = ControlFrame.Hello(1, 1, REMOTE_PEER, ByteArray(ControlFrame.NONCE_SIZE) { 7 }, 0, Segments.MAX_FRAME)
            remoteHello = Segments.split(Channel.Control, ControlFrame.encode(hello), 182, 0)
        }
        private val radio = BlueFalconRadio(
            engine, FakeServer(), test.backgroundScope,
            engineDiscoversOnConnect = true, clock = clock, reportsOncePerScan = true,
        )
        val links = DefaultLinkManager(SELF, radio, test.backgroundScope, clock, RandomBytes { ByteArray(it) { 0x40 } })

        init {
            test.runCurrent()
            links.start()
            test.runCurrent()
            engine.advertise()
        }

        /** The remote app's LINK_KEEPALIVE every 10 s, until the link ends. */
        fun remoteKeepsAlive(test: TestScope) {
            val tx = FakeService(GattProfile.SERVICE, listOf(GattProfile.TX)).characteristics.single()
            test.backgroundScope.launch {
                var sequence = 1
                while (true) {
                    delay(10_000)
                    for (segment in Segments.split(Channel.Control, ControlFrame.encode(ControlFrame.KeepAlive), 182, sequence++)) {
                        engine.characteristicNotifications.emit(CharacteristicNotification(engine.peripherals.value.first(), tx, segment))
                    }
                }
            }
        }
    }

    private companion object {
        val SELF = PeerId(0x7000_0000_0000_0002)
        val REMOTE_PEER = PeerId(0x1000_0000_0000_0001)
    }
}
