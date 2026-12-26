package com.yet1other.bit.messaging.sim

import kotlinx.coroutines.test.advanceTimeBy
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.mesh.wire.PacketType
import com.yet1other.bit.mesh.MeshSendResult
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.PeerDirectory
import com.yet1other.bit.mesh.Reachability
import com.yet1other.bit.testing.Impairment
import com.yet1other.bit.testing.SimAir
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** Delivery over many hops (M3 step 3.6). The directory of the ends is a fake: the links, plus [view] for the far peers. */
class HopChainSimTest {

    private fun directory(view: StateFlow<Map<PeerId, Reachability>>, self: () -> PeerId) = { mesh: MeshRouter, owner: CoroutineScope ->
        object : PeerDirectory {
            override val reachability = combine(mesh.neighborLinks, view) { links, far -> (far - self()) + links.mapValues { Reachability.Nearby } }
                .stateIn(owner, SharingStarted.Eagerly, emptyMap())
        }
    }

    /** Calls [onSend] for each directed packet the phone's own stack gives to its mesh (not what it relays). */
    private fun counting(onSend: (PeerId, PacketType) -> Unit) = { router: MeshRouter ->
        object : MeshRouter by router {
            override fun sendDirected(to: PeerId, type: PacketType, payload: ByteArray, padded: Boolean): MeshSendResult =
                router.sendDirected(to, type, payload, padded).also { onSend(to, type) }

            override fun sendDirected(to: PeerId, type: PacketType, payload: ByteArray, padded: Boolean, via: LinkId?): MeshSendResult =
                router.sendDirected(to, type, payload, padded, via).also { onSend(to, type) }
        }
    }

    @Test
    fun aChainOf7HopsDeliversEveryTextExactlyOnceWithLossOnTheLinks() = runTest(timeout = 10.minutes) {
        // N0 ... N7 in a line, each in range of its two neighbors only: 7 hops, 6 relays (MAX_TTL 7).
        val air = SimAir(backgroundScope, 23) { testScheduler.currentTime }
        val names = List(8) { "N$it" }
        for (i in names.indices) for (j in i + 2 until names.size) air.setInRange(names[i], names[j], false)
        val view = MutableStateFlow<Map<PeerId, Reachability>>(emptyMap())
        val nodes = ArrayList<SimNode>()
        val sends = IntArray(names.size) // sealed packets each end gives to its mesh
        names.forEachIndexed { i, name ->
            val ends = i == 0 || i == names.lastIndex
            nodes += SimNode(name, air, this, 23L * 31 + i, directory = if (ends) directory(view) { nodes[i].self } else null,
                wrapRouter = counting { to, type -> if (ends && type == PacketType.NoiseTransport && to == nodes[names.lastIndex - i].self) sends[i]++ })
        }
        nodes.forEach { it.start() }
        awaitUntil("the chain is linked", maxMs = 120_000) {
            (0 until nodes.lastIndex).all { nodes[it + 1].self in nodes[it].runtime.nearby.value }
        }
        val a = nodes.first()
        val b = nodes.last()
        view.value = mapOf(a.self to Reachability.ViaHops(6), b.self to Reachability.ViaHops(6))
        air.impairment = Impairment(loss = 0.05, duplicate = 0.02, reorder = 0.02)

        val texts = List(6) { "t$it" }
        texts.forEach { a.send(a.chatWith(b), it) }
        b.send(b.chatWith(a), "back")
        awaitUntil("every text Delivered", maxMs = 15 * 60_000L, stepMs = 1_000) {
            a.sentStatus().values.all { it == "DELIVERED" } && b.sentStatus()["back"] == "DELIVERED"
        }
        assertEquals(texts, b.received().sorted(), "each once at B")
        assertEquals(listOf("back"), a.received())
        assertEquals(true, nodes[3].runtime.diagnostics().mesh.relayedPackets > 0, "through the middle of the chain")
        assertEquals(true, air.lostWrites > 0, "with loss")

        // Sends on the air (review 3.6 finding 4): the database has one row per text whatever comes, so count them.
        air.impairment = Impairment()
        advanceTimeBy(10 * 60_000L) // the ack resends end too
        val settled = sends.toList()
        for ((end, sealed, own) in listOf(Triple(a, settled.first(), texts.size), Triple(b, settled.last(), 1))) {
            val diagnostics = end.runtime.diagnostics()
            val inbox = diagnostics.inbox
            // Over relays the hop ack of an ack never comes back, so an ack always goes 3 times (2 resends), also with no
            // loss; several texts can share one. The count starts again with a second copy of a text, with a link that goes
            // with an ack on it, and with a new session.
            val starts = inbox.messagesReceived + inbox.duplicateMessagesReceived + inbox.acksResentOnLinkDrop +
                diagnostics.sessions.handshakesCompleted
            assertTrue(inbox.acksSent <= 3 * starts, "acks: $inbox")
            // Absolute, so a loop of these does not raise the limit above. 10: a link seldom goes here, and never in a loop.
            assertTrue(inbox.acksResentOnLinkDrop <= 10, "link drops: $inbox")
            // The rest: each own text, again at most once here, and one confirmation per session.
            assertTrue(sealed - inbox.acksSent in own..2 * own + diagnostics.sessions.handshakesCompleted, "sealed $settled, $inbox")
        }
        assertTrue(a.runtime.diagnostics().inbox.acksResentUnconfirmed <= 2, "2 resends for the ack of one text")
        assertTrue(b.runtime.diagnostics().inbox.acksResentUnconfirmed <= 2 * texts.size, "2 resends per ack")
        for (end in listOf(a, b)) assertTrue(end.runtime.diagnostics().requeuedOnLinkDrop <= texts.size, "no drop loop")
        advanceTimeBy(10 * 60_000L)
        assertEquals(settled, sends.toList(), "silent once all is acked")
    }

    @Test
    fun twoGroupsSplitQueueWithoutSpinningAndRejoinThroughOneRelayExactlyOnce() = runTest(timeout = 10.minutes) {
        // {A1, A2} and {B1, B2} start together (through A1-B1), then split; R, in range of A2 and B2 only, is off
        // meanwhile and joins them when it starts again. (A2 and B2 here: A1 and B1 end up centrals, which do not take
        // R as a second central until the link budgets of 3.7; a request to the radio owner.)
        val air = SimAir(backgroundScope, 29) { testScheduler.currentTime }
        val view = MutableStateFlow<Map<PeerId, Reachability>>(emptyMap())
        val crossSends = HashMap<String, Int>()
        val transports = HashMap<String, Int>()
        val groupA = listOf("A1", "A2")
        val groupB = listOf("B1", "B2")
        air.setInRange("R", "A1", false)
        air.setInRange("R", "B1", false)
        // Together through A1 and B1 at first.
        for (x in groupA) for (y in groupB) if (x != "A1" || y != "B1") air.setInRange(x, y, false)
        val far = HashMap<String, Set<PeerId>>()
        val nodes = LinkedHashMap<String, SimNode>()
        for ((i, name) in (groupA + groupB).withIndex()) {
            nodes[name] = SimNode(
                name, air, this, 29L * 31 + i,
                directory = directory(view) { nodes.getValue(name).self },
                wrapRouter = counting { to, type ->
                    if (to in far[name].orEmpty()) crossSends[name] = (crossSends[name] ?: 0) + 1
                    if (type == PacketType.NoiseTransport) transports[name] = (transports[name] ?: 0) + 1
                },
            )
        }
        nodes.values.forEach { it.start() }
        val r = SimNode("R", air, this, 29L * 31 + 9)
        val (a1, a2, b1, b2) = listOf("A1", "A2", "B1", "B2").map(nodes::getValue)
        awaitUntil("A2-A1-B1-B2 linked", maxMs = 120_000) {
            a2.self in a1.runtime.nearby.value && b1.self in a1.runtime.nearby.value && b2.self in b1.runtime.nearby.value
        }
        for (name in groupA) far[name] = groupB.map { nodes.getValue(it).self }.toSet()
        for (name in groupB) far[name] = groupA.map { nodes.getValue(it).self }.toSet()
        a1.send(a1.chatWith(b1), "before")
        awaitUntil("delivered directly", maxMs = 60_000) { a1.sentStatus()["before"] == "DELIVERED" }

        // Split. The directory says out of range at once.
        air.setInRange("A1", "B1", false)
        view.value = (groupA + groupB).associate { nodes.getValue(it).self to Reachability.OutOfRange(lastSeenMs = 0) }
        awaitUntil("the groups are apart", maxMs = 60_000) { b1.self !in a1.runtime.nearby.value && a2.self !in b2.runtime.nearby.value }
        a1.send(a1.chatWith(b1), "a1 to b1")
        a2.send(a2.chatWith(b2), "a2 to b2")
        b2.send(b2.chatWith(a1), "b2 to a1")
        advanceTimeBy(5_000)
        crossSends.clear()
        advanceTimeBy(10 * 60_000L) // ten minutes apart
        assertEquals(emptyMap(), crossSends, "nothing is sent across while split")
        assertEquals(setOf("QUEUED"), listOf(a1.sentStatus()["a1 to b1"], a2.sentStatus()["a2 to b2"], b2.sentStatus()["b2 to a1"]).toSet())

        // Rejoin through R.
        transports.clear()
        r.start()
        awaitUntil("R links A2 and B2", maxMs = 120_000) { r.self in a2.runtime.nearby.value && r.self in b2.runtime.nearby.value }
        val hops = mapOf("A1" to 2, "B1" to 2, "A2" to 1, "B2" to 1) // relays to the far side's nearer phone; enough for 3.6
        view.value = (groupA + groupB).associate { nodes.getValue(it).self to Reachability.ViaHops(hops.getValue(it)) }
        awaitUntil("everything Delivered", maxMs = 10 * 60_000L, stepMs = 1_000) {
            a1.sentStatus()["a1 to b1"] == "DELIVERED" && a2.sentStatus()["a2 to b2"] == "DELIVERED" && b2.sentStatus()["b2 to a1"] == "DELIVERED"
        }
        assertEquals(listOf("a1 to b1", "before").sorted(), b1.received().sorted(), "each once")
        assertEquals(listOf("a2 to b2"), b2.received())
        assertEquals(listOf("b2 to a1"), a1.received())

        // Sends on the air since the rejoin (review 3.6 finding 4), with no loss: a text goes at most twice (again in the
        // session that replaces the old one); a text received is acked at most 4 times (2 unconfirmed resends, and once
        // for that second copy). A2 and B2 also prove their new link with R once (LINK_BIND).
        advanceTimeBy(10 * 60_000L)
        val settled = transports.toMap()
        val most = mapOf("A1" to 2 + 4, "A2" to 2 + 1, "B1" to 4, "B2" to 2 + 4 + 1)
        for ((name, max) in most) {
            assertTrue((settled[name] ?: 0) in 1..max, "$name sealed ${settled[name]}, at most $max")
            assertTrue(nodes.getValue(name).runtime.diagnostics().inbox.acksResentUnconfirmed <= 2, "$name: 2 resends per ack")
            assertTrue(nodes.getValue(name).runtime.diagnostics().requeuedOnLinkDrop <= 1, "$name: no drop loop")
        }
        advanceTimeBy(10 * 60_000L)
        assertEquals(settled, transports.toMap(), "silent once all is acked")
    }
}
