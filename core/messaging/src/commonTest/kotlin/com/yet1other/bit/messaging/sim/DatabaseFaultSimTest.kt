package com.yet1other.bit.messaging.sim

import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.testing.SimAir
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A database that refuses a write (a full disk) and works again later, without a restart. An exception that leaves a job of
 * the runtime ends the whole simulated phone, as it ends the app: every test here also fails then.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DatabaseFaultSimTest {
    private class Two(val a: SimNode, val b: SimNode, val air: SimAir, val chat: Long, val chatOfB: Long)

    private suspend fun TestScope.two(seed: Long): Two {
        val air = SimAir(backgroundScope, seed) { testScheduler.currentTime }
        val a = SimNode("A", air, this, seed * 31 + 1).also { it.start() }
        val b = SimNode("B", air, this, seed * 31 + 2).also { it.start() }
        awaitUntil("a session") { a.runtime.nearby.value.isNotEmpty() && b.runtime.nearby.value.isNotEmpty() }
        advanceTimeBy(5_000)
        return Two(a, b, air, a.chatWith(b), b.chatWith(a))
    }

    private companion object {
        const val MINUTE = 60_000L
    }

    private suspend fun SimNode.statusOf(text: String) = sentStatus()[text]

    /** Both ways, whatever failed before. */
    private suspend fun TestScope.textsStillGo(p: Two) {
        p.a.send(p.chat, "after, from A")
        p.b.send(p.chatOfB, "after, from B")
        awaitUntil("texts go both ways", maxMs = 5_000) {
            p.a.statusOf("after, from A") == "DELIVERED" && p.b.statusOf("after, from B") == "DELIVERED"
        }
    }

    @Test
    fun aTextThatCannotBeStoredIsNotAckedAndComesAgain() = runTest(timeout = 10.minutes) {
        val p = two(701)
        p.b.disk.full()
        p.a.send(p.chat, "hello")
        advanceTimeBy(20_000)
        assertEquals(emptyList(), p.b.received())
        assertEquals("SENT", p.a.statusOf("hello"), "the phone has the packet, not the text")
        assertTrue(p.b.runtime.diagnostics().inbox.payloadsNotStored > 0)

        p.b.disk.works()
        awaitUntil("Delivered", maxMs = 2 * 60_000L) { p.a.statusOf("hello") == "DELIVERED" }
        assertEquals(listOf("hello"), p.b.received())
        textsStillGo(p)
    }

    /** The peer sends its ack once: the state is written later, with no packet more. */
    @Test
    fun anAckThatCannotBeStoredIsStoredLater() = runTest(timeout = 10.minutes) {
        val p = two(702)
        p.a.send(p.chat, "hello")
        p.a.disk.fullAfterTheSend()
        awaitUntil("the ack", maxMs = 10_000) { p.a.runtime.diagnostics().openDeliveries == 0 }
        advanceTimeBy(60_000)
        assertTrue(p.a.statusOf("hello") != "DELIVERED")
        val copies = p.b.runtime.diagnostics().inbox.duplicateMessagesReceived

        p.a.disk.works()
        awaitUntil("Delivered", maxMs = 61_000) { p.a.statusOf("hello") == "DELIVERED" }
        assertEquals(copies, p.b.runtime.diagnostics().inbox.duplicateMessagesReceived)
        textsStillGo(p)
    }

    /** The retry pauses for up to 60 s, and a stop ends it. */
    @Test
    fun anAckThatCouldNotBeStoredIsStoredByTheStop() = runTest(timeout = 10.minutes) {
        val p = two(720)
        p.a.send(p.chat, "hello")
        p.a.disk.fullAfterTheSend()
        awaitUntil("the ack", maxMs = 10_000) { p.a.runtime.diagnostics().openDeliveries == 0 }
        advanceTimeBy(60_000)
        p.a.disk.works()
        assertTrue(p.a.statusOf("hello") != "DELIVERED")
        p.a.runtime.stop()
        assertEquals("DELIVERED", p.a.statusOf("hello"))
    }

    @Test
    fun aTextThatCannotBeStoredIsNotSentAndTheCallerLearnsIt() = runTest(timeout = 10.minutes) {
        val p = two(703)
        p.a.disk.full()
        assertFailsWith<Exception> { p.a.runtime.sendText(p.chat, "lost") }
        advanceTimeBy(10_000)
        assertEquals(emptyList(), p.b.received())
        assertEquals(0, p.a.runtime.diagnostics().openDeliveries)

        p.a.disk.works()
        advanceTimeBy(60_000)
        assertEquals(emptyList(), p.b.received(), "nothing goes by itself")
        textsStillGo(p)
    }

    /** That a text was tried is stored before it goes (ADR-048 §3): it waits for the room. */
    @Test
    fun aTextWaitsWhileItsFirstTryCannotBeStored() = runTest(timeout = 10.minutes) {
        val p = two(719)
        p.a.send(p.chat, "hello")
        p.a.disk.full()
        advanceTimeBy(20_000)
        assertEquals(emptyList(), p.b.received())

        p.a.disk.works()
        awaitUntil("Delivered", maxMs = 3_000) { p.a.statusOf("hello") == "DELIVERED" }
        textsStillGo(p)
    }

    /** The row to send is read again, not taken for a deleted one. */
    @Test
    fun aTextThatCannotBeReadWaitsAndGoes() = runTest(timeout = 10.minutes) {
        val p = two(704)
        p.a.disk.fails = { "m.sender_seq, m.sent_at, m.reply_to" in it } // outgoingForSend
        p.a.send(p.chat, "hello")
        advanceTimeBy(5_000)
        assertEquals(emptyList(), p.b.received())

        p.a.disk.works()
        awaitUntil("Delivered", maxMs = 3_000) { p.a.statusOf("hello") == "DELIVERED" }
    }

    /** A mark is sent once: what the sender of the text could not store it stores later. */
    @Test
    fun aReadMarkThatCannotBeStoredIsStoredLater() = runTest(timeout = 10.minutes) {
        val p = two(705)
        p.a.send(p.chat, "hello")
        awaitUntil("Delivered") { p.a.statusOf("hello") == "DELIVERED" }
        p.a.disk.full()
        p.b.look(p.chatOfB)
        advanceTimeBy(60_000)
        assertEquals("DELIVERED", p.a.statusOf("hello"))
        assertNull(p.b.owedRead(p.a), "the reader has nothing left to send")

        p.a.disk.works()
        awaitUntil("Read", maxMs = 61_000) { p.a.statusOf("hello") == "READ" }
        textsStillGo(p)
    }

    @Test
    fun aChatThatCannotBeMarkedReadTellsThePeerNothing() = runTest(timeout = 10.minutes) {
        val p = two(706)
        p.a.send(p.chat, "hello")
        awaitUntil("Delivered") { p.a.statusOf("hello") == "DELIVERED" }
        p.b.disk.full()
        assertFailsWith<Exception> { p.b.look(p.chatOfB) }
        advanceTimeBy(60_000)
        assertEquals("DELIVERED", p.a.statusOf("hello"))
        assertEquals(1, p.b.unread(p.chatOfB))

        p.b.disk.works()
        p.b.look(p.chatOfB)
        awaitUntil("Read", maxMs = 5_000) { p.a.statusOf("hello") == "READ" }
    }

    /** The rows of the acks owed cannot be read or removed: the acks go again until they can. */
    @Test
    fun owedAcksAreSettledOnceTheDatabaseWorks() = runTest(timeout = 10.minutes) {
        for (reads in listOf(false, true)) {
            val p = two(if (reads) 708 else 707)
            p.b.disk.fails = { "pending_ack" in it && it.trimStart().startsWith(if (reads) "SELECT" else "DELETE") || (reads && "read_owed" in it) }
            p.a.send(p.chat, "hello")
            advanceTimeBy(3 * 60_000)
            assertTrue(p.b.runtime.diagnostics().inbox.databaseFailures > 0)

            p.b.disk.works()
            awaitUntil("settled, reads: $reads", maxMs = 3 * 60_000L) { p.b.owedAcks(p.a) == 0 && p.a.statusOf("hello") == "DELIVERED" }
            assertEquals(listOf("hello"), p.b.received())
            textsStillGo(p)
        }
    }

    @Test
    fun aReactionADeleteAndAVoiceNoteThatCannotBeStoredComeAgain() = runTest(timeout = 10.minutes) {
        val p = two(709)
        val kept = p.a.send(p.chat, "hello")
        val deleted = p.a.send(p.chat, "wrong chat")
        awaitUntil("Delivered") { p.a.sentStatus().values.all { it == "DELIVERED" } }

        p.b.disk.full()
        p.a.react(kept, "👍")
        p.a.delete(deleted)
        val note = p.a.sendVoice(p.chat, List(600) { byteArrayOf(30) + ByteArray(30) }.reduce(ByteArray::plus))
        advanceTimeBy(20_000)
        assertEquals(listOf("me:👍?"), p.a.reactions(p.chat), "not acked")
        assertEquals(emptyList(), p.b.reactions(p.chatOfB))
        assertEquals(listOf("hello", "wrong chat"), p.b.received())

        p.b.disk.works()
        awaitUntil("all of it") {
            p.b.reactions(p.chatOfB) == listOf("peer:👍") && p.a.reactions(p.chat) == listOf("me:👍") &&
                "wrong chat" !in p.b.received() && p.b.mediaState(note) == "COMPLETE"
        }
        textsStillGo(p)
    }

    /** The note is there, its sound cannot be stored. */
    @Test
    fun partsThatCannotBeStoredComeAgain() = runTest(timeout = 10.minutes) {
        val p = two(713)
        p.b.disk.fails = { "INTO media_part" in it }
        val note = p.a.sendVoice(p.chat, List(600) { byteArrayOf(30) + ByteArray(30) }.reduce(ByteArray::plus))
        advanceTimeBy(20_000)
        assertTrue(p.b.runtime.diagnostics().inbox.payloadsNotStored > 0)
        assertTrue(p.b.mediaState(note) != "COMPLETE")
        assertTrue(p.a.runtime.diagnostics().openDeliveries > 0, "not acked")

        p.b.disk.works()
        awaitUntil("whole") { p.b.mediaState(note) == "COMPLETE" && p.a.runtime.diagnostics().openDeliveries == 0 }
        textsStillGo(p)
    }

    /** Review, finding 2: the mark is stored at once and skips a message whose Delivered still waits. */
    @Test
    fun aDeliveredThatWaitsBecomesReadThoughTheMarkWasStoredFirst() = runTest(timeout = 10.minutes) {
        val p = two(714)
        p.a.send(p.chat, "one")
        p.a.send(p.chat, "two")
        p.a.disk.fullAfterTheSend()
        awaitUntil("both acked", maxMs = 10_000) { p.a.runtime.diagnostics().openDeliveries == 0 }
        advanceTimeBy(130_000)
        p.a.disk.works()
        p.b.look(p.chatOfB)
        awaitUntil("the mark", maxMs = 5_000) { p.a.statusOf("two") == "READ" }
        assertTrue(p.a.statusOf("one") != "READ", "the case: the mark came first")

        advanceTimeBy(2 * 60_000)
        assertEquals("READ", p.a.statusOf("one"))
    }

    /** Review, finding 4: Send again puts the message into the state once more, its row looks open. */
    @Test
    fun aDeliveredThatWaitsIsNotReplacedBySendAgain() = runTest(timeout = 10.minutes) {
        val p = two(715)
        val id = p.a.send(p.chat, "hello")
        p.a.disk.fullAfterTheSend()
        awaitUntil("the ack", maxMs = 10_000) { p.a.runtime.diagnostics().openDeliveries == 0 }
        advanceTimeBy(130_000)
        p.air.setInRange("A", "B", false)
        advanceTimeBy(5_000)
        p.a.disk.works()
        assertTrue(p.a.sendAgain(p.chat, id))
        advanceTimeBy(1_000)
        assertEquals("DELIVERED", p.a.statusOf("hello"))
        advanceTimeBy(2 * 60_000)
        assertEquals("DELIVERED", p.a.statusOf("hello"))
    }

    /** Review, findings 5 and 6: the 72 h end before the state is written. The ack came in time, and its time is kept. */
    @Test
    fun aDeliveredThatWaitsIsNotExpiredAndKeepsItsTime() = runTest(timeout = 10.minutes) {
        val p = two(716)
        suspend fun passTo(ms: Long) = advanceTimeBy(ms - testScheduler.currentTime)
        p.air.setInRange("A", "B", false)
        passTo(1 * MINUTE)
        val id = p.a.send(p.chat, "hello")
        // Three steps of the clock that VoiceClock takes for time that passed: 71.7 h.
        for (step in 1..3L) {
            listOf(p.a, p.b).forEach { it.wallShiftMs += 239 * 6 * MINUTE }
            passTo(step * 5 * MINUTE + 1_000)
        }
        p.a.disk.fullAfterTheSend()
        p.air.setInRange("A", "B", true)
        awaitUntil("the ack", maxMs = 2 * MINUTE) { p.a.runtime.diagnostics().openDeliveries == 0 }
        val acked = p.a.now()
        passTo(20 * MINUTE - 500)
        p.a.disk.works()
        assertTrue(p.a.statusOf("hello") != "DELIVERED", "the case: it still waits")

        passTo(22 * MINUTE)
        assertEquals("DELIVERED", p.a.statusOf("hello"))
        val at = assertNotNull(p.a.deliveredAt(p.chat, id))
        assertTrue(at in acked - 1_000..acked, "${at - acked}")
    }

    /** Review, finding 12: the wipe seals the database while writes wait for it. They end, nothing lands. */
    @Test
    fun aWipeEndsTheWritesThatWait() = runTest(timeout = 10.minutes) {
        val p = two(717)
        p.a.send(p.chat, "hello")
        p.a.disk.fullAfterTheSend()
        awaitUntil("the ack", maxMs = 10_000) { p.a.runtime.diagnostics().openDeliveries == 0 }
        p.b.send(p.chatOfB, "unstored")
        advanceTimeBy(10_000)
        var asked = 0
        p.a.wipeGate.seal()
        p.a.disk.fails = { asked++; false }
        advanceTimeBy(10 * 60_000)
        assertEquals(0, asked)
        assertTrue(p.a.statusOnDisk("hello") != "DELIVERED")
    }

    /** A session is told once: without the row the person would be in no list. */
    @Test
    fun aPeerMetWhileTheDiskIsFullIsStoredLater() = runTest(timeout = 10.minutes) {
        val air = SimAir(backgroundScope, 710) { testScheduler.currentTime }
        val a = SimNode("A", air, this, 71).also { it.start() }
        val b = SimNode("B", air, this, 72)
        a.disk.full()
        b.start()
        awaitUntil("a session") { a.runtime.nearby.value.isNotEmpty() }
        advanceTimeBy(60_000)
        assertEquals(0, a.rowCount())

        a.disk.works()
        awaitUntil("the row and what the announces say", maxMs = 5 * 60_000L) { a.row(b.self)?.nickname == "B" }
        assertNotNull(a.row(b.self))
    }

    /** Review, finding 6: who went hours ago is not "seen now" because the row could be written now. */
    @Test
    fun aPeerStoredLaterWasSeenWhenItWasNear() = runTest(timeout = 10.minutes) {
        val air = SimAir(backgroundScope, 718) { testScheduler.currentTime }
        val a = SimNode("A", air, this, 73).also { it.start() }
        val b = SimNode("B", air, this, 74)
        a.disk.full()
        b.start()
        awaitUntil("a session") { a.runtime.nearby.value.isNotEmpty() }
        val near = a.now()
        air.setInRange("A", "B", false)
        advanceTimeBy(60 * MINUTE)

        a.disk.works()
        awaitUntil("the row", maxMs = 61_000) { a.row(b.self) != null }
        val seen = a.row(b.self)?.last_seen ?: 0
        assertTrue(seen in near - 1_000..near + 5 * MINUTE, "${seen - near}")
    }

    /** The clean-up and the Outbox at the start: the phone comes up, and what waits goes once it can be read. */
    @Test
    fun aStartWhileTheDatabaseFailsEndsInAWorkingPhone() = runTest(timeout = 10.minutes) {
        val p = two(711)
        p.air.setInRange("A", "B", false)
        advanceTimeBy(60_000)
        p.a.send(p.chat, "waits")
        p.a.kill()
        p.a.disk.fails = { "outbox" in it.lowercase() || "deleted_message" in it.lowercase() || "user_wrote" in it }
        p.a.start()
        p.air.setInRange("A", "B", true)
        awaitUntil("a session") { p.a.runtime.nearby.value.isNotEmpty() }
        advanceTimeBy(30_000)
        assertEquals(emptyList(), p.b.received())

        p.a.disk.works()
        awaitUntil("Delivered", maxMs = 2 * 60_000L) { p.a.statusOf("waits") == "DELIVERED" }
        textsStillGo(p)
    }

    @Test
    fun aStartThatCannotReadTheIdentityGoesOnOnceItCan() = runTest(timeout = 10.minutes) {
        val p = two(712)
        p.a.kill()
        p.a.disk.fails = { "identity" in it.lowercase() }
        p.a.start(RuntimeMode.Starting)
        advanceTimeBy(60_000)
        assertEquals(RuntimeMode.Starting, p.a.runtime.mode.value)

        p.a.disk.works()
        awaitUntil("up", maxMs = 61_000) { p.a.runtime.mode.value == RuntimeMode.Foreground }
        awaitUntil("a session") { p.a.runtime.nearby.value.isNotEmpty() && p.b.runtime.nearby.value.isNotEmpty() }
        textsStillGo(p)
    }
}
