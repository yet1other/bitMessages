package com.yet1other.bit.protocol

import com.yet1other.bit.mesh.ReceivedPacket
import com.yet1other.bit.mesh.wire.PacketId
import com.yet1other.bit.mesh.wire.PacketType
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkNonces
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which link is whose (ADR-013): only the nonce of the very link, from the session of its peer, in the current session, with no hop between. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkBindTest {
    private val one = LinkId(1)
    private val two = LinkId(2)

    /** Two phones with a session and [one] between them. */
    private fun TestScope.bound(): SessionPair = unbound().also {
        it.ma.linkTo(one, seed = 1)
        it.mb.linkTo(one, seed = 1)
        it.settle(this)
    }

    private fun TestScope.unbound(): SessionPair = sessionPair(linked = false)

    private fun SessionPair.settle(test: TestScope, ms: Long = 1_000) {
        test.advanceTimeBy(ms)
        test.runCurrent()
    }

    private suspend fun SessionPair.bindFromB(nonce: ByteArray) = assertIs<SessionSendResult.Sent>(b.send(ma.self, LinkBind.encode(nonce)))

    /** The bytes of the last packet of B come to A another way. */
    private fun SessionPair.again(hops: Int, link: LinkId) =
        ma.inject(ReceivedPacket(PacketType.NoiseTransport, mb.self, PacketId(-1), hops, link, mb.transports().last().payload, 0))

    @Test
    fun theFormat() {
        val nonce = ByteArray(16) { it.toByte() }
        assertEquals("068110000102030405060708090a0b0c0d0e0f", LinkBind.encode(nonce).toHexString())
        assertContentEquals(nonce, LinkBind.decode(LinkBind.encode(nonce)))
        val whole = LinkBind.encode(nonce)
        val bad = (0 until whole.size).map(whole::copyOf) + listOf(
            whole + 0, whole + whole.drop(1), byteArrayOf(7) + whole.drop(1), byteArrayOf(6, 0x81.toByte(), 17) + ByteArray(17),
            byteArrayOf(6, 0x81.toByte(), 15) + ByteArray(15), whole + byteArrayOf(0x82.toByte(), 0),
        )
        for (bytes in bad) assertNull(LinkBind.decode(bytes), bytes.toHexString())
        // An optional field of a later build is skipped.
        assertContentEquals(nonce, LinkBind.decode(whole + byteArrayOf(5, 1, 9)))
    }

    @Test
    fun bothPhonesProveTheirLinkOnceTheirSessionStands() = runTest {
        val p = bound()
        assertEquals(mapOf(p.mb.self to one), p.a.bound.value)
        assertEquals(mapOf(p.ma.self to one), p.b.bound.value)
        val sent = p.ma.sent.size
        p.settle(this, 60_000)
        assertEquals(sent, p.ma.sent.size, "once, no repeats")
        assertEquals(1, p.a.counters.value.linksBound)
        assertEquals(0, p.a.counters.value.bindsRefused)
    }

    @Test
    fun aNewLinkHasToBeProvenAgain() = runTest {
        val p = bound()
        p.ma.hold = true
        p.mb.hold = true
        p.ma.linkTo(two, seed = 2)
        p.mb.linkTo(two, seed = 2)
        runCurrent()
        assertEquals(emptyMap(), p.a.bound.value, "a reopen has a new id: nothing of the old link counts")
        p.ma.release()
        p.mb.release()
        p.settle(this)
        assertEquals(mapOf(p.mb.self to two), p.a.bound.value)
        assertEquals(mapOf(p.ma.self to two), p.b.bound.value)

        p.ma.links.value = emptyMap()
        runCurrent()
        assertEquals(emptyMap(), p.a.bound.value)
    }

    @Test
    fun aNewSessionProvesTheLinkAgain() = runTest {
        val p = bound()
        p.restartB()
        p.settle(this, 60_000)
        assertEquals(mapOf(p.ma.self to one), p.b.bound.value)
        assertEquals(mapOf(p.mb.self to one), p.a.bound.value)
        assertTrue(p.a.counters.value.linksBound >= 2)
    }

    @Test
    fun aRelayedOneBindsNothing() = runTest {
        val p = unbound()
        // A sees B on its link, and B's packets come over a relay all the same.
        p.b.send(p.ma.self, byteArrayOf(9))
        p.settle(this)
        p.ma.linkTo(one, seed = 1)
        runCurrent()
        val nonce = p.ma.nonces.getValue(one).sent
        p.mb.hold = true
        p.bindFromB(nonce)
        p.again(hops = 1, link = one)
        runCurrent()
        assertEquals(emptyMap(), p.a.bound.value)
        assertEquals(1, p.a.counters.value.bindsRefused)
        // The same bytes with the hop count put back: used up.
        p.again(hops = 0, link = one)
        runCurrent()
        assertEquals(emptyMap(), p.a.bound.value)
        assertEquals(1, p.a.counters.value.replays)
    }

    @Test
    fun onlyTheNonceOfTheVeryLinkBinds() = runTest {
        val p = bound()
        val nonces = p.ma.nonces.getValue(one)
        p.ma.linkTo(two, seed = 2)
        runCurrent()
        p.mb.hold = true
        suspend fun refused(nonce: ByteArray, link: LinkId, hops: Int = 0) {
            val before = p.a.counters.value.bindsRefused
            p.bindFromB(nonce)
            p.again(hops, link)
            runCurrent()
            assertEquals(before + 1, p.a.counters.value.bindsRefused)
            assertEquals(emptyMap(), p.a.bound.value)
        }
        refused(nonces.sent, two) // of the link before
        refused(p.ma.nonces.getValue(two).received, two) // B's own nonce, which B never got from us
        refused(ByteArray(16), two)
        refused(p.ma.nonces.getValue(two).sent, two, hops = 1)
        // Of a link that names another neighbor: B is not the one at its end, whatever it knows.
        p.ma.nonces[LinkId(3)] = LinkNonces(ByteArray(16) { 3 }, ByteArray(16) { 4 })
        val acked = p.ma.acked.size
        p.bindFromB(ByteArray(16) { 3 })
        p.again(hops = 0, link = LinkId(3))
        runCurrent()
        assertEquals(emptyMap(), p.a.bound.value)
        assertEquals(acked, p.ma.acked.size, "the link could still turn out to be B's")
        p.bindFromB(p.ma.nonces.getValue(two).sent)
        p.again(hops = 0, link = two)
        runCurrent()
        assertEquals(mapOf(p.mb.self to two), p.a.bound.value, "the right one")
    }

    @Test
    fun aLostOneGoesAgainUntilItArrives() = runTest {
        val p = unbound()
        p.b.send(p.ma.self, byteArrayOf(9))
        p.settle(this)
        var lost = 0
        p.mb.drop = { type, _ -> type == PacketType.NoiseTransport && lost++ < 2 }
        p.ma.linkTo(one, seed = 1)
        p.mb.linkTo(one, seed = 1)
        p.settle(this)
        assertEquals(emptyMap(), p.a.bound.value)
        p.settle(this, 10_000)
        assertEquals(mapOf(p.mb.self to one), p.a.bound.value)
        val sent = p.mb.sent.size
        p.settle(this, 60_000)
        assertEquals(sent, p.mb.sent.size)
    }

    @Test
    fun onePhoneThatDoesNotSeeTheLinkYetGetsItAgain() = runTest {
        val p = unbound()
        p.b.send(p.ma.self, byteArrayOf(9))
        p.settle(this)
        p.mb.linkTo(one, seed = 1)
        val acks = p.ma.acked.size
        // FakeMesh would call it relayed: as it comes on the air.
        p.mb.hold = true
        p.bindFromB(ByteArray(16))
        p.again(hops = 0, link = one)
        runCurrent()
        assertEquals(acks, p.ma.acked.size, "no hop ack: it has to come again")
        assertEquals(emptyMap(), p.a.bound.value)
    }

    /** B is on its new link already, and the bind overtakes what A sees of it. */
    @Test
    fun aBindThatIsAheadOfTheLinksOrTheNoncesIsTakenLater() = runTest {
        for (late in listOf("the link", "the nonces")) {
            val p = bound()
            val acked = p.ma.acked.size
            p.mb.linkTo(two, seed = 2)
            p.ma.arrivesOn = two
            if (late == "the link") {
                val shown = p.ma.links.value
                p.ma.linkTo(two, seed = 2)
                p.ma.links.value = shown
            } else {
                p.ma.links.value = mapOf(p.mb.self to two)
            }
            p.settle(this)
            assertFalse(p.a.bound.value[p.mb.self] == two, late)
            assertEquals(acked, p.ma.acked.size, "$late: it has to come again")
            p.ma.linkTo(two, seed = 2)
            p.settle(this, 6_000)
            assertEquals(mapOf(p.mb.self to two), p.a.bound.value, late)
            val sent = p.mb.sent.size
            p.settle(this, 60_000)
            assertEquals(sent, p.mb.sent.size, late)
        }
    }

    /** The links come to the owner by another way than the packets: an older set of them can be handled after a good bind. */
    @Test
    fun olderLinksDoNotTakeAGoodBindAway() = runTest {
        val p = bound()
        val old = p.ma.links.value
        p.ma.linkTo(two, seed = 2)
        p.ma.linksNow = p.ma.links.value
        p.ma.links.value = old
        p.ma.arrivesOn = two
        p.mb.linkTo(two, seed = 2)
        p.settle(this)
        assertEquals(mapOf(p.mb.self to two), p.a.bound.value)
        p.ma.links.value = old + (PeerId(77) to LinkId(8))
        p.settle(this)
        assertEquals(mapOf(p.mb.self to two), p.a.bound.value)
        p.ma.linksNow = emptyMap()
        p.ma.links.value = emptyMap()
        p.settle(this)
        assertEquals(emptyMap(), p.a.bound.value)
    }

    @Test
    fun whatIsForTheBoundLinkGoesNoOtherWay() = runTest {
        val p = bound()
        val got = mutableListOf<InboundPayload>()
        backgroundScope.launch { p.a.received.collect(got::add) }
        runCurrent()
        assertIs<SessionSendResult.Sent>(p.b.sendBound(p.ma.self, byteArrayOf(9)))
        assertEquals(one, p.mb.sentTo.last().third)
        runCurrent()
        assertTrue(got.single().bound)

        p.mb.links.value = emptyMap()
        assertEquals(SessionSendResult.NoRoute, p.b.sendBound(p.ma.self, byteArrayOf(9)), "the owner has not heard of the loss yet")
        runCurrent()
        assertEquals(SessionSendResult.NoRoute, p.b.sendBound(p.ma.self, byteArrayOf(9)))
        assertIs<SessionSendResult.Sent>(p.b.send(p.ma.self, byteArrayOf(8)), "a relay takes the rest")
        runCurrent()
        assertFalse(got.last().bound)
    }

    @Test
    fun aHopAnotherLinkOrAnOldSessionIsNotNear() = runTest {
        val p = bound()
        val got = mutableListOf<InboundPayload>()
        backgroundScope.launch { p.a.received.collect(got::add) }
        runCurrent()
        p.mb.hold = true
        for ((hops, link) in listOf(1 to one, 0 to two, 0 to one)) {
            p.b.send(p.ma.self, byteArrayOf(9))
            p.again(hops, link)
            runCurrent()
        }
        assertEquals(listOf(false, false, true), got.map { it.bound })

        // B seals in the session it has; A has a newer one by the time it comes.
        p.b.send(p.ma.self, byteArrayOf(9))
        val old = p.mb.transports().last().payload
        p.mb.hold = false
        p.restartB()
        p.settle(this, 10_000)
        got.clear()
        p.ma.injectFromOther(PacketType.NoiseTransport, old, hops = 0, ingress = one)
        runCurrent()
        assertEquals(listOf(false), got.map { it.bound })
    }

    @Test
    fun aProofOfAnOldSessionBindsNothing() = runTest {
        val p = bound()
        val ofTwo = ByteArray(16) { 42 }
        p.mb.hold = true
        p.bindFromB(ofTwo)
        val old = p.mb.transports().last().payload
        p.mb.hold = false
        p.restartB()
        p.settle(this, 10_000)
        p.ma.nonces[two] = LinkNonces(sent = ofTwo, received = ByteArray(16))
        p.ma.links.value = mapOf(p.mb.self to two)
        runCurrent()
        val refused = p.a.counters.value.bindsRefused
        p.ma.injectFromOther(PacketType.NoiseTransport, old, hops = 0, ingress = two)
        runCurrent()
        assertEquals(refused + 1, p.a.counters.value.bindsRefused)
        assertEquals(emptyMap(), p.a.bound.value)
    }

    @Test
    fun aSessionThatEndedBindsNothing() = runTest {
        val p = bound()
        p.a.close()
        assertEquals(emptyMap(), p.a.bound.value)
    }
}
