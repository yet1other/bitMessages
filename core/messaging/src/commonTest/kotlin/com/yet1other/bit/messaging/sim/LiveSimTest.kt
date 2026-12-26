package com.yet1other.bit.messaging.sim

import com.yet1other.bit.common.bytes.Decoded
import com.yet1other.bit.crypto.DefaultAvatar
import com.yet1other.bit.mesh.wire.LiveMessage
import com.yet1other.bit.mesh.wire.MeshPacket
import com.yet1other.bit.mesh.wire.PacketCodec
import com.yet1other.bit.mesh.wire.PacketId
import com.yet1other.bit.mesh.wire.PacketType
import com.yet1other.bit.messaging.LiveStreamEvent
import com.yet1other.bit.messaging.live.seededKeys
import com.yet1other.bit.protocol.IdentityPacketSigner
import com.yet1other.bit.testing.Impairment
import com.yet1other.bit.testing.SimAir
import com.yet1other.bit.transport.Channel
import com.yet1other.bit.transport.InboundFrame
import com.yet1other.bit.transport.LinkManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The Live area between two phones running the real stack on the simulated air. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveSimTest {

    /** What reaches B's router: every LIVE_MESSAGE frame is noted, may be altered, and more frames can be injected. */
    private class Tap {
        val arrived = mutableListOf<LiveMessage>()
        var alter: (ByteArray) -> ByteArray = { it }
        val injected = MutableSharedFlow<InboundFrame>()

        fun wrap(real: LinkManager): LinkManager = object : LinkManager by real {
            override val inbound: Flow<InboundFrame> = merge(
                real.inbound.onEach { live(it)?.let { packet -> arrived += text(packet) } }
                    .map { if (live(it) == null) it else InboundFrame(it.link, it.channel, alter(it.bytes)) },
                injected,
            )
        }

        private fun text(packet: MeshPacket) = (LiveMessage.decode(packet.payload) as Decoded.Ok).value

        private fun live(frame: InboundFrame): MeshPacket? =
            if (frame.channel != Channel.Mesh) null
            else (PacketCodec.decode(frame.bytes) as? Decoded.Ok)?.value?.takeIf { it.type == PacketType.LiveMessage }
    }

    private class Pair(val a: SimNode, val b: SimNode, val air: SimAir, val tap: Tap)

    private suspend fun TestScope.pair(seed: Long, impairment: Impairment = Impairment()): Pair {
        val air = SimAir(backgroundScope, seed) { testScheduler.currentTime }.also { it.impairment = impairment }
        val tap = Tap()
        val a = SimNode("A", air, this, seed * 31 + 1).also { it.start() }
        val b = SimNode("B", air, this, seed * 31 + 2, wrapLinks = tap::wrap).also { it.start() }
        awaitUntil("both in the area", maxMs = 120_000) { a.inArea() == 1 && b.inArea() == 1 }
        return Pair(a, b, air, tap)
    }

    private fun SimNode.inArea(): Int = live.filterIsInstance<LiveStreamEvent.AreaChanged>().lastOrNull()?.inArea ?: 0

    private suspend fun TestScope.say(from: SimNode, count: Int): List<String> = (1..count).map { "${from.name} $it" }.onEach {
        // Said when there is a link: which of two duplicate links closes, and when, hangs on the seed.
        awaitUntil("a link for $it", maxMs = 60_000, stepMs = 100) { from.sendLive(it) }
        advanceTimeBy(300)
    }

    @Test
    fun withDuplicatesAndReorderEveryTextShowsExactlyOnce() = runTest(timeout = 5.minutes) {
        for (seed in 1L..5L) {
            val p = pair(seed, Impairment(duplicate = 0.4, reorder = 0.2, maxSegment = WHOLE_FRAMES))
            val texts = say(p.a, 30)
            val back = say(p.b, 30)
            advanceTimeBy(5_000)

            assertEquals(texts.sorted(), p.b.liveTexts().sorted(), "seed $seed")
            assertEquals(back.sorted(), p.a.liveTexts().sorted(), "seed $seed")
            assertTrue(p.b.runtime.diagnostics().mesh.broadcastDedupDrops > 0, "the air did duplicate")
            assertEquals(0, p.b.runtime.diagnostics().mesh.badSignatureDrops)
            p.a.kill()
            p.b.kill()
        }
    }

    @Test
    fun withLossAndDuplicatesEveryTextThatArrivesShowsExactlyOnce() = runTest(timeout = 5.minutes) {
        // A broadcast has no retry (ADR-011): a lost frame is a lost text. Nothing else may be missing or doubled.
        var said = 0
        var lost = 0
        for (seed in 1L..5L) {
            val p = pair(seed, Impairment(loss = 0.15, duplicate = 0.3, maxSegment = WHOLE_FRAMES))
            val texts = say(p.a, 40)
            advanceTimeBy(5_000)

            val arrived = p.tap.arrived.map { it.text }
            assertTrue(arrived.size > arrived.distinct().size, "some came twice")
            assertEquals(arrived.distinct().sorted(), p.b.liveTexts().sorted(), "seed $seed")
            said += texts.size
            lost += texts.size - p.b.liveTexts().size
            p.a.kill()
            p.b.kill()
        }
        assertTrue(lost in 1..said / 2, "the air lost $lost of $said")
    }

    @Test
    fun anAlteredTextIsDroppedAndCounted() = runTest(timeout = 5.minutes) {
        val p = pair(seed = 3)
        p.tap.alter = { frame -> frame.copyOf().also { it[60] = (it[60].toInt() xor 1).toByte() } }
        say(p.a, 3)
        advanceTimeBy(2_000)
        assertEquals(3, p.tap.arrived.size)
        assertEquals(emptyList(), p.b.liveTexts())
        assertEquals(3, p.b.runtime.diagnostics().mesh.badSignatureDrops)

        p.tap.alter = { it }
        assertTrue(p.a.sendLive("genuine"))
        advanceTimeBy(2_000)
        assertEquals(listOf("genuine"), p.b.liveTexts())
    }

    @Test
    fun aForgedTextInThePeersNameIsDroppedAndCounted() = runTest(timeout = 5.minutes) {
        val p = pair(seed = 4)
        assertTrue(p.a.sendLive("genuine"))
        advanceTimeBy(2_000)
        val forger = IdentityPacketSigner(seededKeys(66))
        val unsigned = MeshPacket(
            PacketType.LiveMessage, 7, 0, padded = false, fragmentOfSigned = false,
            timestampMs = 1_800_000_000_000L + testScheduler.currentTime, packetId = PacketId(1), sender = p.a.self,
            recipient = null, payload = LiveMessage(ByteArray(16) { 1 }, "forged", null).encode(), signature = null,
        )
        val link = p.b.links.links.value.keys.first()
        val signed = unsigned.withSignature(forger.sign(PacketCodec.signedBytes(unsigned)))
        for (packet in listOf(signed, unsigned)) p.tap.injected.emit(InboundFrame(link, Channel.Mesh, PacketCodec.encode(packet)))
        runCurrent()

        assertEquals(listOf("genuine"), p.b.liveTexts())
        assertEquals(2, p.b.runtime.diagnostics().mesh.badSignatureDrops, "another key, and no signature")
    }

    @Test
    fun goingOutOfRangeAndBackLeavesAndJoinsAgain() = runTest(timeout = 5.minutes) {
        val p = pair(seed = 5)
        p.air.setInRange("A", "B", false)
        awaitUntil("out of the area", maxMs = 120_000) { p.a.inArea() == 0 && p.b.inArea() == 0 }
        assertFalse(p.a.sendLive("nobody"), "no link")
        p.air.setInRange("A", "B", true)
        awaitUntil("back", maxMs = 120_000) { p.a.inArea() == 1 && p.b.inArea() == 1 }
        assertTrue(p.a.sendLive("back"))
        advanceTimeBy(2_000)

        assertEquals(listOf("back"), p.b.liveTexts())
        assertTrue(p.b.live.count { it is LiveStreamEvent.Joined } >= 2)
        assertEquals("A", p.b.live.filterIsInstance<LiveStreamEvent.Joined>().last().sender.nickname)
    }

    @Test
    fun theAnnounceOfARestartedPhoneIsAccepted() = runTest(timeout = 5.minutes) {
        val p = pair(seed = 6)
        p.a.kill()
        awaitUntil("A gone", maxMs = 120_000) { p.b.inArea() == 0 }
        p.a.start()
        awaitUntil("A back", maxMs = 120_000) { p.b.inArea() == 1 && p.a.inArea() == 1 }
        assertTrue(p.a.sendLive("again"))
        advanceTimeBy(2_000)
        assertEquals(listOf("again"), p.b.liveTexts())
    }

    @Test
    fun aChosenAvatarReachesTheOtherPhoneAndSurvivesARestart() = runTest(timeout = 5.minutes) {
        val p = pair(seed = 11)
        fun shownAtB() = p.b.live.filterIsInstance<LiveStreamEvent.Joined>().last().sender.avatarSeed
        assertEquals(DefaultAvatar.seed(p.a.self.value), shownAtB(), "nothing chosen yet")

        p.a.chooseAvatar(0x100501)
        advanceTimeBy(2_000) // less than the announce interval
        assertTrue(p.a.sendLive("with the fox"))
        advanceTimeBy(2_000)
        assertEquals(0x100501, p.b.live.filterIsInstance<LiveStreamEvent.Message>().last().sender.avatarSeed)

        p.a.kill()
        awaitUntil("A gone", maxMs = 120_000) { p.b.inArea() == 0 }
        p.a.start()
        awaitUntil("A back", maxMs = 120_000) { p.b.inArea() == 1 }
        assertEquals(0x100501, shownAtB(), "from A's database")
    }

    @Test
    fun onlyAPeerTheUserWroteToIsKnown() = runTest(timeout = 5.minutes) {
        val p = pair(seed = 7)
        awaitUntil("session", maxMs = 60_000) { p.a.runtime.nearby.value.isNotEmpty() && p.b.runtime.nearby.value.isNotEmpty() }
        assertTrue(p.a.gate.hasSession(p.b.self))
        assertFalse(p.a.gate.isKnownPeer(p.b.self), "it announced and completed a handshake")

        p.a.send(p.a.chatWith(p.b), "hello")
        awaitUntil("delivered") { p.a.sentStatus()["hello"] == "DELIVERED" }
        assertTrue(p.a.gate.isKnownPeer(p.b.self), "the user wrote to it")
        assertFalse(p.b.gate.isKnownPeer(p.a.self), "it only sent messages")

        val (a, b) = p.a.self to p.b.self
        for (node in listOf(p.a, p.b)) {
            node.kill()
            node.start()
        }
        advanceTimeBy(1_000)
        assertTrue(p.a.gate.isKnownPeer(b), "after a restart, from the database")
        assertFalse(p.b.gate.isKnownPeer(a), "incoming history alone, after a restart")
    }

    @Test
    fun aPeerStaysKnownWhenAllOwnMessagesToItAreDeleted() = runTest(timeout = 5.minutes) {
        for (forEveryone in listOf(true, false)) {
            val p = pair(seed = 9)
            awaitUntil("session", maxMs = 60_000) { p.a.runtime.nearby.value.isNotEmpty() && p.b.runtime.nearby.value.isNotEmpty() }
            val chat = p.a.chatWith(p.b)
            val ids = listOf("one", "two").map { p.a.send(chat, it) }
            awaitUntil("delivered") { p.a.sentStatus().values.toList() == listOf("DELIVERED", "DELIVERED") }
            val peer = p.b.self

            p.a.delete(*ids.toTypedArray(), forEveryone = forEveryone)
            assertTrue(p.a.chatRows(chat).isEmpty(), "no own message left")
            assertTrue(p.a.gate.isKnownPeer(peer))

            p.a.kill()
            p.a.start()
            advanceTimeBy(1_000)
            assertTrue(p.a.gate.isKnownPeer(peer), "after a restart (forEveryone=$forEveryone)")
            p.a.kill()
            p.b.kill()
        }
    }

    @Test
    fun aHungLiveCollectorLeavesPrivateMessagesAndTheSilenceCheckWorking() = runTest(timeout = 5.minutes) {
        val p = pair(seed = 8)
        // In this air A, the first phone, links to both others; B and C do not link to each other.
        val c = SimNode("C", p.air, this, 999).also { it.start() }
        awaitUntil("all nearby", maxMs = 120_000) { p.a.runtime.nearby.value.size == 2 && p.a.inArea() == 2 }
        val before = p.a.runtime.diagnostics().mesh
        p.a.onLive = { awaitCancellation() }

        // More than the 64 + 256 frames that fit in front of a blocked collector.
        val flood = launch {
            repeat(400) {
                c.sendLive("flood $it")
                delay(50)
            }
        }
        advanceTimeBy(15_000)
        val sentAt = testScheduler.currentTime
        p.b.send(p.b.chatWith(p.a), "during the flood")
        awaitUntil("delivered during the flood", maxMs = 5_000, stepMs = 50) { p.b.sentStatus()["during the flood"] == "DELIVERED" }
        println("private message during a Live flood: delivered after ${testScheduler.currentTime - sentAt} ms")
        flood.join()
        advanceTimeBy(2_000)
        p.b.send(p.b.chatWith(p.a), "after it")
        awaitUntil("delivered after the flood", maxMs = 5_000) { p.b.sentStatus()["after it"] == "DELIVERED" }
        assertEquals(listOf("during the flood", "after it"), p.a.received())
        assertEquals(0, p.b.runtime.diagnostics().hopAckTimeouts, "the hop acks came")
        val stats = p.a.runtime.diagnostics()
        assertTrue(stats.mesh.packetsIn - before.packetsIn >= 320, "the flood came through")
        assertTrue(stats.liveTextsDropped > 250, "dropped ${stats.liveTextsDropped}")
        assertEquals(2, p.a.links.links.value.values.map { it.neighborHint }.distinct().size, "the links stay up")

        // Nothing is heard any more and no disconnect is reported: only the silence check can end the links.
        p.air.impairment = Impairment(loss = 1.0)
        advanceTimeBy(40_000)
        assertTrue(p.a.links.links.value.isNotEmpty(), "before the 45 s")
        advanceTimeBy(10_000)
        assertEquals(emptyMap(), p.a.links.links.value.toMap())
    }

    @Test
    fun privateMessagesGoOnWhileLiveIsFloodedAndTheCollectorIsSlow() = runTest(timeout = 5.minutes) {
        val p = pair(seed = 9)
        awaitUntil("session", maxMs = 60_000) { p.a.runtime.nearby.value.isNotEmpty() && p.b.runtime.nearby.value.isNotEmpty() }
        p.b.onLive = { delay(500) }
        val chat = p.a.chatWith(p.b)
        val texts = (1..10).map { "private $it" }
        for (text in texts) {
            repeat(30) {
                p.a.sendLive("live")
                delay(40)
            }
            p.a.send(chat, text)
        }
        awaitUntil("all delivered", maxMs = 10_000) { texts.all { p.a.sentStatus()[it] == "DELIVERED" } }
        assertEquals(texts, p.b.received())
        assertTrue(p.b.runtime.diagnostics().liveTextsDropped > 0)
    }

    @Test
    fun typingReactionsAndDeletesWorkWhileLiveIsFlooded() = runTest(timeout = 5.minutes) {
        val p = pair(seed = 10)
        awaitUntil("session", maxMs = 60_000) { p.a.runtime.nearby.value.isNotEmpty() && p.b.runtime.nearby.value.isNotEmpty() }
        val (atA, atB) = p.a.chatWith(p.b) to p.b.chatWith(p.a)
        val kept = p.a.send(atA, "kept")
        val deleted = p.a.send(atA, "deleted")
        awaitUntil("both at B", maxMs = 10_000) { p.b.received().size == 2 }
        p.b.onLive = { awaitCancellation() }
        val flood = launch {
            while (true) {
                p.a.sendLive("live")
                delay(50)
            }
        }
        advanceTimeBy(20_000)
        assertTrue(p.b.runtime.diagnostics().liveTextsDropped > 300, "more than the buffers of the mesh hold")

        p.a.typing(atA, true)
        awaitUntil("B sees A typing", maxMs = 5_000, stepMs = 100) { p.a.self in p.b.runtime.typing.value }
        p.a.typing(atA, false)
        awaitUntil("and that A stopped", maxMs = 5_000, stepMs = 100) { p.b.runtime.typing.value.isEmpty() }
        p.b.react(kept, "\uD83D\uDC4D")
        awaitUntil("the reaction at A, acked to B", maxMs = 5_000, stepMs = 100) {
            p.a.reactions(atA) == listOf("peer:\uD83D\uDC4D") && p.b.reactions(atB) == listOf("me:\uD83D\uDC4D")
        }
        p.a.delete(deleted)
        awaitUntil("deleted at B", maxMs = 5_000, stepMs = 100) { p.b.received() == listOf("kept") }
        assertTrue(flood.isActive, "flooded all the time")
        flood.cancel()
    }

    private companion object {
        /** One GATT write = one frame, so loss and duplicates hit whole packets. */
        const val WHOLE_FRAMES = 2_000
    }
}
