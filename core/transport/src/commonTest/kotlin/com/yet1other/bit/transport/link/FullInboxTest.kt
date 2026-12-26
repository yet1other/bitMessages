package com.yet1other.bit.transport.link

import com.yet1other.bit.common.state.ActorStateOwner
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.transport.Channel
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.frame.ControlFrame
import com.yet1other.bit.transport.frame.Segments
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.RadioEvent
import com.yet1other.bit.transport.radio.WriteResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel as KChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Start, Stop and Drained arrive, in order, when the link manager's inbox takes nothing more. */
@OptIn(ExperimentalCoroutinesApi::class)
class FullInboxTest {

    /** The radio reports no Disconnected, so only our own Drained ends a closing link. */
    private class Phone(private val test: TestScope) : BleRadio {
        private val channel = KChannel<RadioEvent>(KChannel.UNLIMITED)
        override val events: Flow<RadioEvent> = channel.receiveAsFlow()
        var scanning = false
        var advertising = false
        val hungUp = ArrayList<RadioDeviceRef>()
        var onHangUp: () -> Unit = {}
        override fun startScan() { scanning = true }
        override fun stopScan() { scanning = false }
        override fun startAdvertising() { advertising = true }
        override fun stopAdvertising() { advertising = false }
        override fun connect(ref: RadioDeviceRef.Remote) = Unit
        override fun disconnect(ref: RadioDeviceRef) {
            hungUp += ref
            onHangUp()
        }
        override suspend fun write(ref: RadioDeviceRef, segment: ByteArray) = WriteResult.Sent

        val links = DefaultLinkManager(PeerId(1), this, test.backgroundScope, MonotonicClock { test.currentTime }, RandomBytes { ByteArray(it) { 0x40 } })

        init {
            test.runCurrent()
            links.start()
            channel.trySend(RadioEvent.AdapterChanged(true))
            test.runCurrent()
        }

        fun link() {
            val hello = ControlFrame.Hello(1, 1, PeerId(2), ByteArray(ControlFrame.NONCE_SIZE) { 1 }, 0, Segments.MAX_FRAME)
            channel.trySend(RadioEvent.PeripheralReady(SESSION, 182))
            Segments.split(Channel.Control, ControlFrame.encode(hello), 182, 0).forEach { channel.trySend(RadioEvent.SegmentReceived(SESSION, it)) }
            test.advanceTimeBy(100)
            assertEquals(1, links.links.value.size)
        }

        /** Until it refuses one: an owner that waits takes one more than the inbox holds. */
        fun fill() {
            var taken = 0
            while (links.offer(STALE)) check(++taken <= 2 * ActorStateOwner.DEFAULT_INBOX) { "the inbox has no bound" }
        }
    }

    @Test
    fun aStopArrives() = runTest {
        val phone = Phone(this)
        phone.link()

        phone.fill()
        phone.links.stop()
        advanceTimeBy(2_000)

        assertFalse(phone.links.state.value.running)
        assertEquals(emptyMap(), phone.links.state.value.links)
        assertFalse(phone.scanning || phone.advertising)
        assertEquals(listOf<RadioDeviceRef>(SESSION), phone.hungUp)
    }

    @Test
    fun aStartArrives() = runTest {
        val phone = Phone(this)
        phone.links.stop()
        runCurrent()
        assertFalse(phone.scanning)

        phone.fill()
        phone.links.start()
        runCurrent()

        assertTrue(phone.links.state.value.running)
        assertTrue(phone.scanning && phone.advertising)
    }

    @Test
    fun theyKeepTheirOrder() = runTest {
        for (startLast in listOf(true, false)) {
            val phone = Phone(this)
            phone.link()
            // The first one still finds room, the later ones do not.
            repeat(ActorStateOwner.DEFAULT_INBOX) { assertTrue(phone.links.offer(STALE)) }
            phone.links.stop()
            phone.links.start()
            if (!startLast) phone.links.stop()
            advanceTimeBy(2_000)

            assertEquals(startLast, phone.links.state.value.running)
            assertEquals(startLast, phone.scanning)
            assertEquals(emptyMap(), phone.links.state.value.links, "the old link did not end")
            assertEquals(0, phone.links.state.value.unexpectedEvents)
        }
    }

    @Test
    fun aDrainedLinkLeaves() = runTest {
        val phone = Phone(this)
        phone.link()

        phone.onHangUp = phone::fill // just before the writer says Drained
        phone.links.stop()
        advanceTimeBy(2_000)

        assertEquals(listOf<RadioDeviceRef>(SESSION), phone.hungUp)
        assertEquals(emptyMap(), phone.links.state.value.links, "it would stay Closing for ever")
    }

    private companion object {
        val SESSION = RadioDeviceRef.Session("session")
        val STALE = LinkEvent.Silent(RadioDeviceRef.Session("nobody"))
    }
}
