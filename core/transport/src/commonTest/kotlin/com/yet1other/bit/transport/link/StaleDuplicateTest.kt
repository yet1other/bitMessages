package com.yet1other.bit.transport.link

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkNonces
import com.yet1other.bit.transport.LinkRole
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.RadioEvent
import com.yet1other.bit.transport.radio.WriteResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The duplicate rule when the neighbor keeps a link we already ended (review of the hop-ack liveness, finding 1).
 * Two phones, each central and peripheral at once, under real link managers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StaleDuplicateTest {

    private class Connection(val central: Phone, val peripheral: Phone, val session: RadioDeviceRef.Session) {
        var open = true
        var stalled = false

        /** The peripheral's hang-up does nothing (iOS, or Android with the connection held by another GATT server). */
        var held = false
    }

    /** One phone and its radio. [scans] false: it only advertises. */
    private class Phone(val id: PeerId, val scope: CoroutineScope, val now: () -> Long, var scans: Boolean) : BleRadio {
        lateinit var other: Phone
        val connections: MutableList<Connection> = ArrayList()
        var connects = 0
        private val channel = Channel<RadioEvent>(Channel.UNLIMITED)
        override val events = channel.receiveAsFlow()
        private val remote get() = RadioDeviceRef.Remote("phone-${other.id}")
        private var scan: Job? = null
        private var nonce = id.hashCode()
        val links = DefaultLinkManager(id, this, scope, MonotonicClock(now), RandomBytes { n -> nonce++.let { v -> ByteArray(n) { if (it < 4) (v shr (8 * it)).toByte() else id.value.toByte() } } })

        fun deliver(event: RadioEvent) {
            channel.trySend(event)
        }

        fun start() {
            deliver(RadioEvent.AdapterChanged(true))
            links.start()
        }

        fun ready(): LinkId? = links.links.value.keys.singleOrNull()

        override fun startScan() {
            if (scan == null) scan = scope.launch {
                while (isActive) {
                    if (scans) deliver(RadioEvent.Discovered(remote))
                    delay(1_000)
                }
            }
        }

        override fun stopScan() = Unit
        override fun startAdvertising() = Unit
        override fun stopAdvertising() = Unit

        override fun connect(ref: RadioDeviceRef.Remote) {
            connects++
            scope.launch {
                delay(50)
                val c = Connection(this@Phone, other, RadioDeviceRef.Session("${other.id}-$connects"))
                connections += c
                other.connections += c
                deliver(RadioEvent.CentralConnected(ref))
                delay(100)
                other.deliver(RadioEvent.PeripheralReady(c.session, 182))
                deliver(RadioEvent.CentralReady(ref, 182))
            }
        }

        private fun find(ref: RadioDeviceRef) = connections.lastOrNull {
            it.open && if (ref is RadioDeviceRef.Session) it.peripheral === this && it.session == ref else it.central === this
        }

        override fun disconnect(ref: RadioDeviceRef) {
            val c = find(ref) ?: return
            if (c.held && c.peripheral === this) return
            c.open = false
            c.central.let { it.deliver(RadioEvent.Disconnected(it.remote)) }
            c.peripheral.deliver(RadioEvent.Disconnected(c.session))
        }

        override suspend fun write(ref: RadioDeviceRef, segment: ByteArray): WriteResult {
            delay(8)
            val c = find(ref) ?: return WriteResult.Disconnected
            scope.launch {
                delay(10)
                if (!c.open || c.stalled) return@launch
                if (c.central === this@Phone) other.deliver(RadioEvent.SegmentReceived(c.session, segment))
                else other.deliver(RadioEvent.SegmentReceived(other.remote, segment))
            }
            return WriteResult.Sent
        }
    }

    private fun TestScope.phones(lowScans: Boolean = true, highScans: Boolean = true): Pair<Phone, Phone> {
        val low = Phone(PeerId(1), backgroundScope, { currentTime }, lowScans)
        val high = Phone(PeerId(2), backgroundScope, { currentTime }, highScans)
        low.other = high
        high.other = low
        return low to high
    }

    /** The one link each phone kept is the same: each has the other's nonces the other way round. */
    private fun assertCrossed(low: Phone, high: Phone, message: String) {
        val a = assertNotNull(low.links.links.value.values.single().nonces)
        val b = assertNotNull(high.links.links.value.values.single().nonces)
        assertEquals(a, LinkNonces(sent = b.received, received = b.sent), message)
        assertNotEquals(a, b, message)
    }

    private fun TestScope.waitFor(limitMs: Long, done: () -> Boolean): Long? {
        val start = currentTime
        while (currentTime - start < limitMs) {
            if (done()) return currentTime - start
            advanceTimeBy(10)
        }
        return null
    }

    @Test
    fun aLinkTheNeighborStillCountsReadyAfterWeEndedItDoesNotRefuseOurNewOnesForEver() = runTest {
        // The neighbor has the lower PeerId and is the central; our hang-up at 10 s does not reach it.
        val (low, high) = phones(highScans = false)
        low.start()
        high.start()
        assertNotNull(waitFor(5_000) { low.ready() != null && high.ready() != null })
        advanceTimeBy(1_000)
        high.scans = true
        val stale = low.ready()!!
        low.connections.single().run { stalled = true; held = true }
        high.links.sendAwaitingHopAck(high.ready()!!, PairAir.frame(1), packetId = 1)

        assertNotNull(waitFor(11_000) { high.ready() == null }, "we close after 10 s")
        val took = waitFor(40_000) { low.ready().let { it != null && it != stale } && high.ready() != null }
        assertTrue(took != null && took < 5_000, "linked again after $took ms and ${high.connects} connects")
        assertEquals(2, high.connects, "one refused as a duplicate, the next one kept")

        val (lowLink, highLink) = low.ready() to high.ready()
        advanceTimeBy(120_000)
        assertEquals(lowLink to highLink, low.ready() to high.ready(), "and both keep it")
        assertCrossed(low, high, "after the refused one")
        assertEquals(2, high.connects)
    }

    @Test
    fun anOrdinaryDuplicateStillEndsOnTheLowerPeerIdsCentralLink() = runTest {
        for (offsetMs in 0L..600L step 20) {
            val (low, high) = phones()
            high.start()
            advanceTimeBy(offsetMs)
            low.start()
            advanceTimeBy(30_000)
            assertNotNull(low.ready(), "offset $offsetMs")
            assertNotNull(high.ready(), "offset $offsetMs")
            assertEquals(1, low.connections.count { it.open }, "offset $offsetMs: both kept the same one")
            assertEquals(LinkRole.Central, low.links.links.value.values.single().role, "offset $offsetMs")
            assertCrossed(low, high, "offset $offsetMs")
            low.links.stop()
            high.links.stop()
            advanceTimeBy(5_000)
        }
    }
}
