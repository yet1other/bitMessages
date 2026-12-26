package com.yet1other.bit.transport.link

import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkNonces
import com.yet1other.bit.transport.PeerId
import com.yet1other.bit.transport.frame.ControlFrame
import com.yet1other.bit.transport.frame.Segments
import com.yet1other.bit.transport.radio.RadioDeviceRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The LINK_HELLO nonces of a link, as LINK_BIND needs them (ADR-013). The duplicate link is in [StaleDuplicateTest]. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkNoncesTest {

    /** Two phones, linked. The peripheral is not told when its central leaves (iOS), so a reconnect is a reopen. */
    private class Pair(private val test: TestScope) {
        val air = PairAir(test.backgroundScope) { test.currentTime }.apply { peripheral.toldOfCentralDisconnect = false }
        val central = air.Phone(air.central, PeerId(1))
        val peripheral = air.Phone(air.peripheral, PeerId(2))

        /** Every value each link had in [DefaultLinkManager.links], per phone. */
        val seen = listOf(central, peripheral).associateWith { HashMap<LinkId, MutableSet<LinkNonces?>>() }

        init {
            for ((phone, values) in seen) test.backgroundScope.launch {
                phone.links.links.collect { links -> links.values.forEach { values.getOrPut(it.id) { HashSet() } += it.nonces } }
            }
            waitFor { central.ready() != null && peripheral.ready() != null }
        }

        fun waitFor(done: () -> Boolean) {
            val end = test.currentTime + 20_000
            while (!done()) {
                check(test.currentTime < end) { "not in 20 s" }
                test.advanceTimeBy(10)
                test.runCurrent()
            }
        }

        fun reconnect() {
            val before = central.ready()
            central.links.disconnectAll()
            waitFor { central.ready().let { it != null && it != before } }
        }

        fun nonces(phone: PairAir.Phone) = assertNotNull(phone.links.links.value.values.single().nonces)

        fun assertCrossed() {
            val a = nonces(central)
            val b = nonces(peripheral)
            assertEquals(a, LinkNonces(sent = b.received, received = b.sent))
            assertFalse(a.sent.contentEquals(a.received))
            for ((phone, values) in seen) for ((id, pairs) in values) {
                assertEquals(1, pairs.size, "${phone.radio.name} $id: from its first moment, and never another")
                assertNotNull(pairs.single())
            }
        }
    }

    @Test
    fun bothPhonesSeeTheSameTwoTheOtherWayRound() = runTest {
        val pair = Pair(this)
        pair.assertCrossed()
        advanceTimeBy(120_000)
        pair.assertCrossed()
    }

    @Test
    fun aReopenedLinkHasAnIdAndAPairOfItsOwn() = runTest {
        val pair = Pair(this)
        val old = pair.peripheral.ready() to pair.nonces(pair.peripheral)

        pair.reconnect()
        pair.waitFor { pair.peripheral.ready().let { it != null && it != old.first } }

        pair.assertCrossed()
        val new = pair.nonces(pair.peripheral)
        assertFalse(new.sent.contentEquals(old.second.sent))
        assertFalse(new.received.contentEquals(old.second.received))
    }

    @Test
    fun aLinkReopenedAgainBeforeItWasReadyHasThePairOfTheLastHellos() = runTest {
        val pair = Pair(this)
        fun waiting() = pair.peripheral.links.state.value.links.values.single()
        val old = waiting().id
        // The peripheral gets the LINK_HELLOs only, so its reopened link waits for proof.
        pair.air.central.loses = { Segments.startsHello(it) != true }
        pair.reconnect()
        val first = waiting()
        assertNotEquals(old, first.id)
        assertTrue(first.awaitingProof)
        advanceTimeBy(500)

        pair.reconnect()
        val second = waiting()
        assertEquals(first.id, second.id, "the same link, answered again")
        assertTrue(second.awaitingProof)
        assertNotEquals(first.ownNonce, second.ownNonce)
        assertNotEquals(first.peerNonce, second.peerNonce)
        assertEquals(null, pair.peripheral.ready())

        pair.air.central.loses = { false }
        pair.central.links.sendAnnounceRequest(pair.central.ready()!!, PeerId(9)) // the proof
        pair.waitFor { pair.peripheral.ready() != null }
        assertEquals(first.id, pair.peripheral.ready())
        pair.assertCrossed()
    }

    @Test
    fun aHelloOnADeadSessionOpensALinkThatIsReadyAtOnceWithBoth() {
        val session = RadioDeviceRef.Session("s")
        val own = List(16) { 5.toByte() }
        val hello = ControlFrame.Hello(1, 1, PeerId(2), ByteArray(16) { 6 }, 0, 2_048)
        val state = LinkManagerState(self = PeerId(1), running = true, adapterOn = true, deadSessions = mapOf(session to 100))
        val next = LinkReducer().reduce(state, LinkEvent.Control(session, hello, own))
        val nonces = next.state.readyLinks.values.single().nonces
        assertEquals(LinkNonces(ByteArray(16) { 5 }, ByteArray(16) { 6 }), nonces)
        assertEquals(own, next.effects.filterIsInstance<LinkEffect.OpenLink>().single().ownNonce, "the one that goes out")
    }

    @Test
    fun nobodyCanChangeThemAndTheyDoNotShowInText() {
        val sent = ByteArray(16) { 0x5A }
        val received = ByteArray(16) { 0x3C }
        val nonces = LinkNonces(sent, received)
        sent[0] = 0
        received[0] = 0
        nonces.sent[1] = 0
        nonces.received[1] = 0
        assertEquals(LinkNonces(ByteArray(16) { 0x5A }, ByteArray(16) { 0x3C }), nonces)
        assertEquals(LinkNonces(ByteArray(16) { 0x5A }, ByteArray(16) { 0x3C }).hashCode(), nonces.hashCode())
        assertNotEquals(LinkNonces(ByteArray(16) { 0x3C }, ByteArray(16) { 0x5A }), nonces)
        assertEquals("LinkNonces", nonces.toString())
    }
}
