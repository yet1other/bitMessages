package com.yet1other.bit.messaging.sim

import com.yet1other.bit.database.message.MessageDao
import com.yet1other.bit.domain.outbox.OutboxTimeLimit
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.ReceivedPacket
import com.yet1other.bit.mesh.wire.PacketType
import com.yet1other.bit.messaging.EditTextResult
import com.yet1other.bit.messaging.voice.VoiceParts
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.testing.Impairment
import com.yet1other.bit.testing.SimAir
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Editing a sent text between two phones on the simulated air (ADR-048). "*": shown as edited, "?": the peer has not acked it. */
@OptIn(ExperimentalCoroutinesApi::class)
class EditSimTest {
    private val edits = PeerCapabilities.SUPPORTED
    private val noEdits = PeerCapabilities(PeerCapabilities.SUPPORTED.features and PeerCapabilities.EDIT.inv())

    /** Loses what this phone receives in the session: at the sender every end-to-end ack, at the receiver every message. */
    private class Deaf {
        var on = false
        fun wrap(router: MeshRouter): MeshRouter = object : MeshRouter by router {
            override val received: Flow<ReceivedPacket> = router.received.filter { !on || it.type != PacketType.NoiseTransport }
        }
    }

    private class Two(val a: SimNode, val b: SimNode, val air: SimAir, val atA: Long, val atB: Long, val deafA: Deaf, val deafB: Deaf) {
        suspend fun texts() = a.texts(atA) to b.texts(atB)
        val editsAtB get() = b.runtime.diagnostics().inbox.let { it.editsApplied + it.editsIgnored }
    }

    private suspend fun TestScope.two(seed: Long, ofB: PeerCapabilities = edits, impairment: Impairment = Impairment(), messages: (MessageDao) -> MessageDao = { it }): Two {
        val air = SimAir(backgroundScope, seed) { testScheduler.currentTime }
        air.impairment = impairment
        val deafA = Deaf()
        val deafB = Deaf()
        val a = SimNode("A", air, this, seed * 31 + 1, wrapRouter = deafA::wrap, capabilities = edits, wrapMessages = messages).also { it.start() }
        val b = SimNode("B", air, this, seed * 31 + 2, wrapRouter = deafB::wrap, capabilities = ofB).also { it.start() }
        awaitUntil("a session") { a.runtime.nearby.value.isNotEmpty() && b.runtime.nearby.value.isNotEmpty() }
        advanceTimeBy(5_000)
        return Two(a, b, air, a.chatWith(b), b.chatWith(a), deafA, deafB)
    }

    private infix fun List<String>.and(other: List<String>) = this to other

    @Test
    fun anEditReachesThePeerOnceAndIsNoNewMessage() = runTest(timeout = 10.minutes) {
        val p = two(801)
        val lunch = p.a.send(p.atA, "lunch at 1?")
        awaitUntil("delivered") { p.a.sentStatus()["lunch at 1?"] == "DELIVERED" }
        p.b.look(p.atB)
        p.b.send(p.atB, "yes", replyTo = lunch)
        awaitUntil("all of it") { p.a.received() == listOf("yes") && p.a.sentStatus()["lunch at 1?"] == "READ" }

        p.a.edit(p.atA, lunch, " lunch at 2? ")
        awaitUntil("the new text on both", maxMs = 5_000) { p.texts() == (listOf("lunch at 2?*", "yes") and listOf("lunch at 2?*", "yes")) }

        assertEquals(0, p.b.unread(p.atB))
        assertEquals("lunch at 2?", p.b.chatRows(p.atB).single { it.body == "yes" }.reply_body)
        assertEquals("READ", p.a.sentStatus()["lunch at 2?"])
        advanceTimeBy(5.minutes)
        assertEquals(1, p.editsAtB)
        assertEquals(0, p.b.owedAcks(p.a))
        assertEquals(0, p.a.runtime.diagnostics().openDeliveries)
    }

    @Test
    fun aTextThatNeverWentOutArrivesAsWrittenLast() = runTest(timeout = 10.minutes) {
        val p = two(802)
        p.air.setInRange("A", "B", false)
        advanceTimeBy(1.minutes)
        val id = p.a.send(p.atA, "old")
        advanceTimeBy(5.minutes)
        p.a.edit(p.atA, id, "newer")
        p.a.kill()
        p.a.start()
        p.a.edit(p.atA, id, "new")

        p.air.setInRange("A", "B", true)
        awaitUntil("delivered") { p.a.sentStatus()["new"] == "DELIVERED" }
        assertEquals(listOf("new") and listOf("new"), p.texts())
        advanceTimeBy(1.minutes)
        assertEquals(0, p.editsAtB)
    }

    /** B has the first text and A cannot know: every ack is lost. */
    @Test
    fun anEditWaitsForDeliveredWithoutAPacket() = runTest(timeout = 10.minutes) {
        val p = two(803)
        p.deafA.on = true
        val id = p.a.send(p.atA, "old")
        awaitUntil("B has it", maxMs = 5_000) { p.b.received() == listOf("old") }

        p.a.edit(p.atA, id, "new")
        assertEquals(1, p.a.runtime.diagnostics().openDeliveries, "delivery does not know the edit")
        advanceTimeBy(10.minutes)
        assertEquals(listOf("new*?") and listOf("old"), p.texts())
        assertEquals(0, p.editsAtB)

        p.deafA.on = false
        awaitUntil("the edit follows the message") { p.texts() == (listOf("new*") and listOf("new*")) }
    }

    /** A's disk refuses only the ack, so its message is READ and never DELIVERED. */
    @Test
    fun aReadMarkReleasesTheEditWhenTheAckCannotBeStored() = runTest(timeout = 10.minutes) {
        val p = two(814)
        p.deafA.on = true
        val id = p.a.send(p.atA, "old")
        awaitUntil("B has it", maxMs = 5_000) { p.b.received() == listOf("old") }
        p.a.edit(p.atA, id, "new")
        p.a.disk.fails = { "SET state = 'DONE'" in it }
        p.deafA.on = false
        p.b.look(p.atB)

        awaitUntil("the edit went") { p.b.texts(p.atB) == listOf("new*") }
        assertEquals("READ", p.a.sentStatus()["new"])

        p.a.disk.works()
        awaitUntil("all is closed") { p.a.texts(p.atA) == listOf("new*") && p.a.runtime.diagnostics().openDeliveries == 0 }
    }

    /** The one that goes may arrive twice, as after a lost ack or in a new session: B acks a copy and changes nothing (ADR-048 §4). */
    @Test
    fun aNewerEditTakesTheOneBeforeOutOfDelivery() = runTest(timeout = 10.minutes) { newerEdit(815) }

    private suspend fun TestScope.newerEdit(seed: Long) {
        val p = two(seed)
        val id = p.a.send(p.atA, "old")
        awaitUntil("delivered") { p.a.sentStatus()["old"] == "DELIVERED" }
        p.air.setInRange("A", "B", false)
        advanceTimeBy(1.minutes)

        p.a.edit(p.atA, id, "newer")
        advanceTimeBy(1_000)
        p.a.edit(p.atA, id, "new")
        advanceTimeBy(1_000)
        assertEquals(1, p.a.runtime.diagnostics().openDeliveries)

        p.air.setInRange("A", "B", true)
        awaitUntil("both", stepMs = 20) {
            assertTrue(p.b.texts(p.atB).single() in listOf("old", "new*"), "the one before is never shown")
            p.texts() == (listOf("new*") and listOf("new*"))
        }
        advanceTimeBy(1.minutes)
        assertEquals(listOf("new*") and listOf("new*"), p.texts())
        assertEquals(1, p.b.runtime.diagnostics().inbox.editsApplied)
        assertEquals(0, p.a.runtime.diagnostics().openDeliveries)
    }

    /** The Delivered that releases the first edit is stored, and delivery has not heard of that edit yet: the second one closes it now. */
    @Test
    fun anEditWhileTheOneBeforeIsReleasedLeavesNothingOpen() = runTest(timeout = 10.minutes) {
        val gate = CompletableDeferred<Unit>()
        var held = false
        val p = two(816, messages = { dao ->
            object : MessageDao by dao {
                override suspend fun markDelivered(messageId: ByteArray, atMs: Long) = dao.markDelivered(messageId, atMs).also { edit ->
                    if (edit != null) {
                        held = true
                        gate.await()
                    }
                }
            }
        })
        p.deafA.on = true
        val id = p.a.send(p.atA, "old")
        awaitUntil("B has it", maxMs = 5_000) { p.b.received() == listOf("old") }
        p.a.edit(p.atA, id, "newer")
        p.deafA.on = false
        awaitUntil("released") { held }

        val second = async { p.a.edit(p.atA, id, "new") }
        advanceTimeBy(1_000)
        gate.complete(Unit)
        second.await()

        awaitUntil("both") { p.texts() == (listOf("new*") and listOf("new*")) }
        advanceTimeBy(1.minutes)
        assertEquals(0, p.a.runtime.diagnostics().openDeliveries)
    }

    @Test
    fun aWaitingEditSurvivesARestart() = runTest(timeout = 10.minutes) {
        val p = two(804)
        p.deafA.on = true
        val id = p.a.send(p.atA, "old")
        awaitUntil("B has it", maxMs = 5_000) { p.b.received() == listOf("old") }
        p.a.edit(p.atA, id, "new")
        p.a.kill()
        p.a.start()
        advanceTimeBy(2.minutes)
        assertEquals(listOf("new*?") and listOf("old"), p.texts())

        p.deafA.on = false
        awaitUntil("the edit follows the message") { p.texts() == (listOf("new*") and listOf("new*")) }
    }

    /** B never had the first text: it gets the new one as the message. */
    @Test
    fun aTryThatWasLostStillCounts() = runTest(timeout = 10.minutes) {
        val p = two(805)
        p.deafB.on = true
        val id = p.a.send(p.atA, "old")
        advanceTimeBy(10_000)
        p.a.edit(p.atA, id, "new")
        advanceTimeBy(1.minutes)
        assertEquals(listOf("new*?") and emptyList(), p.texts())

        p.deafB.on = false
        awaitUntil("both") { p.texts() == (listOf("new*") and listOf("new*")) }
        assertEquals(listOf("new"), p.b.received(), "never the old one")
    }

    /** The attempt read the old text and hangs before it is sent: nothing but the read itself can tell the edit of it. */
    @Test
    fun anEditBetweenTheReadAndTheSendReachesThePeer() = runTest(timeout = 10.minutes) {
        var gate: CompletableDeferred<Unit>? = null
        val p = two(813, messages = { dao ->
            object : MessageDao by dao {
                override suspend fun outgoingForSend(messageId: ByteArray, takes: (photo: Boolean) -> Boolean) =
                    dao.outgoingForSend(messageId, takes).also { gate?.await() }
            }
        })
        gate = CompletableDeferred()
        val id = p.a.send(p.atA, "old")
        advanceTimeBy(100)
        p.a.edit(p.atA, id, "new")
        gate.complete(Unit)

        awaitUntil("the old text goes first", maxMs = 5_000, stepMs = 5) { p.b.received() == listOf("old") }
        awaitUntil("the edit follows", maxMs = 5_000) { p.texts() == (listOf("new*") and listOf("new*")) }
    }

    /** The edit is made in any moment of a first send. */
    @Test
    fun anEditInTheMiddleOfASendIsNeverLost() = runTest(timeout = 10.minutes) {
        val p = two(806)
        for (ms in 0L..120L step 5) {
            val id = p.a.send(p.atA, "old $ms")
            advanceTimeBy(ms)
            p.a.edit(p.atA, id, "new $ms")
            awaitUntil("B has new $ms", maxMs = 60_000, stepMs = 50) { p.b.received().lastOrNull() == "new $ms" }
        }
        awaitUntil("all acked") { p.a.texts(p.atA).none { it.endsWith("?") } }
        assertEquals(p.a.texts(p.atA), p.b.texts(p.atB), "both say edited, or neither does")
        assertTrue(p.a.texts(p.atA).any { it.endsWith("*") } && p.a.texts(p.atA).any { !it.endsWith("*") }, "the case: before and after the read")
    }

    @Test
    fun aRestartBetweenTheEditAndItsAckSendsItAgain() = runTest(timeout = 10.minutes) {
        val p = two(807)
        val id = p.a.send(p.atA, "old")
        awaitUntil("delivered") { p.a.sentStatus()["old"] == "DELIVERED" }
        p.deafA.on = true
        p.a.edit(p.atA, id, "new")
        awaitUntil("B has the edit", maxMs = 5_000) { p.b.received() == listOf("new") }
        p.a.kill()
        p.deafA.on = false
        p.a.start()

        assertEquals(listOf("new*?"), p.a.texts(p.atA))
        awaitUntil("acked") { p.a.texts(p.atA) == listOf("new*") }
        assertEquals(listOf("new*"), p.b.texts(p.atB))
        assertEquals(1, p.b.runtime.diagnostics().inbox.editsApplied, "a copy changes nothing")
    }

    @Test
    fun anOlderPhoneKeepsTheFirstTextUntilItIsUpdated() = runTest(timeout = 10.minutes) {
        val p = two(808, ofB = noEdits)
        val id = p.a.send(p.atA, "old")
        awaitUntil("delivered") { p.a.sentStatus()["old"] == "DELIVERED" }
        p.a.edit(p.atA, id, "newer")
        p.a.edit(p.atA, id, "new")
        advanceTimeBy(10.minutes)
        assertEquals(listOf("new*?") and listOf("old"), p.texts())
        assertEquals(0, p.editsAtB)
        assertEquals(0, p.b.runtime.diagnostics().inbox.malformedPayloads, "nothing it does not know was sent")
        p.a.send(p.atA, "other texts go")
        awaitUntil("they do", maxMs = 5_000) { p.b.received().size == 2 }

        p.b.kill()
        p.b.capabilities = edits
        p.b.start()
        awaitUntil("the new text") { p.texts() == (listOf("new*", "other texts go") and listOf("new*", "other texts go")) }
        assertEquals(1, p.editsAtB, "only the last edit")
    }

    /** B has the text of the first try, A learns nothing of it for the whole time limit. */
    @Test
    fun aFailedTextGoesAgainWithTheNewTextAndTheEditFollows() = runTest(timeout = 10.minutes) {
        val p = two(809)
        p.deafA.on = true
        val id = p.a.send(p.atA, "old")
        awaitUntil("B has it", maxMs = 5_000) { p.b.received() == listOf("old") }
        p.a.edit(p.atA, id, "new")
        p.air.setInRange("A", "B", false)
        repeat(4) {
            for (phone in listOf(p.a, p.b)) phone.wallShiftMs += OutboxTimeLimit.inWholeMilliseconds / 4
            advanceTimeBy(VoiceParts.EXPIRY_CHECK_MS + 1_000)
        }
        assertEquals("FAILED", p.a.sentStatus()["new"])
        p.deafA.on = false
        p.air.setInRange("A", "B", true)
        advanceTimeBy(2.minutes)
        assertEquals(listOf("new*?") and listOf("old"), p.texts(), "a failed message sends nothing, its edit neither")

        assertTrue(p.a.sendAgain(p.atA, id))
        awaitUntil("both") { p.texts() == (listOf("new*") and listOf("new*")) }
    }

    @Test
    fun aDeletedMessageTakesItsEditAlong() = runTest(timeout = 10.minutes) {
        val p = two(810)
        val delivered = p.a.send(p.atA, "one")
        awaitUntil("delivered") { p.a.sentStatus()["one"] == "DELIVERED" }
        p.deafA.on = true
        val waiting = p.a.send(p.atA, "two")
        awaitUntil("B has both", maxMs = 5_000) { p.b.received() == listOf("one", "two") }

        p.a.edit(p.atA, delivered, "one new")
        p.a.edit(p.atA, waiting, "two new")
        p.a.delete(delivered, waiting)
        p.deafA.on = false
        awaitUntil("gone on both") { p.texts() == (emptyList<String>() and emptyList()) && p.a.runtime.diagnostics().openDeliveries == 0 }
        advanceTimeBy(5.minutes)
        assertEquals(emptyList<String>() and emptyList(), p.texts())
        assertEquals(EditTextResult.NoSuchMessage, p.a.runtime.editText(p.atA, delivered, "again"))
    }

    /** B deleted the message for itself: the edit is acked and brings nothing back. */
    @Test
    fun anEditOfAMessageThePeerDeletedEnds() = runTest(timeout = 10.minutes) {
        val p = two(811)
        val id = p.a.send(p.atA, "old")
        awaitUntil("delivered") { p.a.sentStatus()["old"] == "DELIVERED" }
        p.b.delete(id, forEveryone = false)
        p.a.edit(p.atA, id, "new")
        awaitUntil("acked", maxMs = 5_000) { p.texts() == (listOf("new*") and emptyList()) }
    }

    @Test
    fun whatMayNotBeEditedIsRefused() = runTest(timeout = 10.minutes) {
        val p = two(812)
        val id = p.a.send(p.atA, "old")
        awaitUntil("delivered") { p.a.sentStatus()["old"] == "DELIVERED" }
        assertEquals(EditTextResult.Invalid, p.a.runtime.editText(p.atA, id, "  "))
        assertEquals(EditTextResult.Invalid, p.a.runtime.editText(p.atA, id, "é".repeat(2_049)))
        assertEquals(EditTextResult.NotAllowed, p.b.runtime.editText(p.atB, id, "not mine"))
        p.a.wallShiftMs = 48.hours.inWholeMilliseconds
        assertEquals(EditTextResult.NotAllowed, p.a.runtime.editText(p.atA, id, "too late"))
        assertEquals(listOf("old") and listOf("old"), p.texts())
    }

    /** Lost, doubled and late packets, a link that drops and a phone that restarts: in the end both have the last text. */
    @Test
    fun aBadLinkEndsWithTheLastTextOnBothPhones() = runTest(timeout = 20.minutes) {
        for (seed in 821L..826L) {
            val p = two(seed, impairment = Impairment(loss = 0.05, duplicate = 0.05, reorder = 0.10, maxSegment = 512))
            val ids = List(4) { p.a.send(p.atA, "text $it") }
            repeat(3) { round ->
                ids.forEachIndexed { i, id ->
                    p.a.edit(p.atA, id, "text $i, edit $round")
                    advanceTimeBy(300)
                }
                if (round == 0) p.air.dropLinks("A", "B")
                if (round == 1) {
                    p.a.kill()
                    p.a.start()
                }
            }
            awaitUntil("both, seed $seed") {
                val (a, b) = p.texts()
                a == b && a.size == 4 && a.all { "edit 2" in it && !it.endsWith("?") } && p.a.runtime.diagnostics().openDeliveries == 0
            }
            assertTrue(p.air.lostWrites > 0 && p.air.duplicatedWrites > 0, "seed $seed: a bad link")
            p.a.kill()
            p.b.kill()
        }
    }
}
