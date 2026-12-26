package com.yet1other.bit.messaging.sim

import com.yet1other.bit.domain.file.FileLimits
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.wire.PacketType
import com.yet1other.bit.messaging.DeleteMessagesResult
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.SendFileResult
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.messaging.voice.VoiceParts
import com.yet1other.bit.protocol.PeerCapabilities
import com.yet1other.bit.testing.Impairment
import com.yet1other.bit.testing.SimAir
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** Files over the simulated mesh (ADR-049 §3): who asks, stops, waits and ends. The chunks are moved by hand ([bring]). */
@OptIn(ExperimentalCoroutinesApi::class)
class FileSimTest {
    /** What this build announces by itself. */
    private val takesFiles = PeerCapabilities.SUPPORTED

    /** A build from before files. */
    private val noFiles = PeerCapabilities(PeerCapabilities.SUPPORTED.features and PeerCapabilities.FILE.inv())
    private val content = Random(1).nextBytes(100_000)

    private class Pair(val air: SimAir, val a: SimNode, val b: SimNode, val chatA: Long, val chatB: Long)

    private suspend fun TestScope.linked(seed: Long, b: PeerCapabilities = takesFiles, wrapA: (MeshRouter) -> MeshRouter = { it }): Pair {
        val air = SimAir(backgroundScope, seed) { testScheduler.currentTime }
        val nodeA = SimNode("A", air, this, seed * 31 + 1, capabilities = takesFiles, wrapRouter = wrapA)
        val nodeB = SimNode("B", air, this, seed * 31 + 2, capabilities = b)
        listOf(nodeA, nodeB).forEach { it.start() }
        awaitUntil("a session both ways", maxMs = 60_000) { nodeA.runtime.nearby.value.isNotEmpty() && nodeB.runtime.nearby.value.isNotEmpty() }
        return Pair(air, nodeA, nodeB, nodeA.chatWith(nodeB), nodeB.chatWith(nodeA))
    }

    private suspend fun SimNode.sendFile(chat: Long, bytes: ByteArray = content, name: String = "a.pdf", caption: String = ""): MessageId {
        files.contents["/tmp/$name"] = bytes
        return assertIs<SendFileResult.Committed>(runtime.sendFile(chat, "/tmp/$name", name, caption)).id.also { files.contents -= "/tmp/$name" }
    }

    private suspend fun SimNode.state(id: MessageId) = file(id)?.state

    private fun SimNode.stored() = files.contents.keys.count { it.startsWith("/files/") }

    private suspend fun TestScope.offered(p: Pair, caption: String = ""): MessageId {
        val id = p.a.sendFile(p.chatA, caption = caption)
        awaitUntil("the offer") { p.b.state(id) == "OFFERED" }
        return id
    }

    /** Both apps were closed for [ms]. */
    private fun later(p: Pair, ms: Long) = listOf(p.a, p.b).onEach { it.kill() }.forEach {
        it.wallShiftMs += ms
        it.start()
    }

    /** B asked, and A knows. */
    private suspend fun TestScope.wanted(p: Pair, id: MessageId) {
        p.b.runtime.acceptFile(p.chatB, id)
        awaitUntil("the accept at A") { p.a.state(id) == "WANTED" && id in p.a.transfer.sending }
        assertTrue(id in p.b.transfer.receiving)
    }

    private suspend fun TestScope.settled(p: Pair) = awaitUntil("nothing on its way") {
        listOf(p.a, p.b).all { it.runtime.diagnostics().openDeliveries == 0 }
    }

    @Test
    fun aFileComesOnlyOnceItIsAskedForAndIsThenWholeOnBothSides() = runTest(timeout = 10.minutes) {
        val p = linked(161)
        val id = offered(p, caption = " read this ")

        awaitUntil("Delivered") { p.a.status(id) == "DELIVERED" }
        assertEquals(listOf("read this"), p.b.texts(p.chatB))
        assertEquals("a.pdf" to 100_000L, assertNotNull(p.b.file(id)).let { it.name to it.size })
        assertEquals(1 to 0, p.a.stored() to p.b.stored(), "nothing comes by itself")
        assertTrue(p.a.transfer.sending.isEmpty())
        assertNull(p.b.runtime.openableFile(p.chatB, id))

        wanted(p, id)
        p.a.bring(id, p.b)
        assertEquals("COMPLETE", p.b.state(id))
        awaitUntil("A hears of it") { p.a.state(id) == "COMPLETE" }

        assertTrue(p.a.transfer.sending.isEmpty() && p.b.transfer.receiving.isEmpty())
        for ((node, chat) in listOf(p.a to p.chatA, p.b to p.chatB)) {
            val path = assertNotNull(node.runtime.openableFile(chat, id))
            assertEquals("a.pdf", path.substringAfterLast('/'))
            assertContentEquals(content, node.files.contents[path])
            assertNull(node.runtime.openableFile(chat + 1, id), "not through another chat")
        }
        settled(p)
    }

    @Test
    fun anOfferWaitsForAPeerThatTakesNoFiles() = runTest(timeout = 10.minutes) {
        val p = linked(162, b = noFiles)
        val id = p.a.sendFile(p.chatA)
        p.a.send(p.chatA, "a text goes")
        awaitUntil("the text") { "a text goes" in p.b.received() }
        advanceTimeBy(2 * 60_000L)
        assertNull(p.b.file(id))
        assertEquals("OFFERED", p.a.state(id))

        p.b.kill()
        p.b.capabilities = takesFiles
        p.b.start()
        awaitUntil("the offer after an update") { p.b.state(id) == "OFFERED" }
    }

    @Test
    fun whatCannotBeSentLeavesNothingBehind() = runTest(timeout = 10.minutes) {
        val p = linked(163)
        p.a.files.contents["/tmp/a"] = content
        p.a.files.contents["/tmp/empty"] = ByteArray(0)
        p.a.files.contents["/tmp/big"] = ByteArray(FileLimits.MAX_BYTES.toInt() + 1)
        val send = p.a.runtime::sendFile
        assertEquals(SendFileResult.Invalid, send(p.chatA, "/tmp/empty", "a.pdf", "", null))
        assertEquals(SendFileResult.Invalid, send(p.chatA, "/tmp/big", "a.pdf", "", null))
        assertEquals(SendFileResult.Invalid, send(p.chatA, "/tmp/none", "a.pdf", "", null))
        assertEquals(SendFileResult.Invalid, send(p.chatA, "/tmp/a", "..", "", null))
        assertEquals(SendFileResult.Invalid, send(p.chatA, "/tmp/a", "a.pdf", "a".repeat(FileLimits.MAX_CAPTION_BYTES + 1), null))
        assertEquals(SendFileResult.NoSuchChat, send(99, "/tmp/a", "a.pdf", "", null))
        assertEquals(emptyList(), p.a.texts(p.chatA))
        assertEquals(0, p.a.stored())
    }

    @Test
    fun aDeclinedFileCanBeAskedForUntilItsSenderTakesItBack() = runTest(timeout = 10.minutes) {
        val p = linked(164)
        val id = offered(p)

        p.b.runtime.cancelFile(p.chatB, id)
        awaitUntil("the decline") { p.a.state(id) == "CANCELLED" }
        assertEquals("CANCELLED", p.b.state(id))
        wanted(p, id)
        p.a.bring(id, p.b, chunks = 32)
        assertEquals(1, p.b.stored())

        p.a.runtime.cancelFile(p.chatA, id)
        assertTrue(p.a.transfer.sending.isEmpty(), "it stops at once")
        awaitUntil("the cancel at B") { p.b.state(id) == "CANCELLED" }
        assertTrue(p.b.transfer.receiving.isEmpty())
        awaitUntil("what came is gone") { p.b.stored() == 0 }
        assertEquals(1, p.a.stored(), "the sender keeps its file")

        p.b.runtime.acceptFile(p.chatB, id)
        advanceTimeBy(5_000)
        assertEquals("CANCELLED" to "CANCELLED", p.a.state(id) to p.b.state(id), "it was taken back")
        settled(p)
    }

    @Test
    fun theReceiverStopsAndAsksAgainFromTheStart() = runTest(timeout = 10.minutes) {
        val p = linked(165)
        val id = offered(p)
        wanted(p, id)
        p.a.bring(id, p.b, chunks = 32)
        val first = p.b.transfer.receiving.getValue(id)

        p.b.runtime.cancelFile(p.chatB, id)
        awaitUntil("the cancel at A") { p.a.state(id) == "CANCELLED" }
        assertTrue(p.a.transfer.sending.isEmpty() && p.b.transfer.receiving.isEmpty())

        wanted(p, id)
        // What the first try still says is not of this one.
        p.b.transfer.progress.arrived(first, 80)
        p.b.transfer.progress.allArrived(first)
        assertEquals("WANTED" to 0L, p.b.file(id)?.let { it.state to it.next_chunk })
        p.a.bring(id, p.b)
        awaitUntil("whole") { p.a.state(id) == "COMPLETE" && p.b.state(id) == "COMPLETE" }
        awaitUntil("the first try is gone from the disk") { p.b.stored() == 1 }
    }

    @Test
    fun aFileGoesOnAfterBothWereStoppedAndTheRestIsAskedFor() = runTest(timeout = 10.minutes) {
        val p = linked(166)
        val id = offered(p)
        wanted(p, id)
        p.a.bring(id, p.b, chunks = 32)
        val key = p.a.transfer.sending.getValue(id).key
        p.a.kill()
        p.b.kill()
        p.a.start()
        p.b.start()
        awaitUntil("B knows it", maxMs = 60_000) { id in p.b.transfer.receiving }
        val job = p.b.transfer.receiving.getValue(id)
        assertEquals(32, job.nextChunk)

        advanceTimeBy(60_000)
        assertTrue(p.a.transfer.sending.isEmpty(), "A waits until it is asked")
        p.b.transfer.progress.askForTheRest(job)
        awaitUntil("A goes on from there", maxMs = 60_000) { p.a.transfer.sending[id]?.nextChunk == 32L }
        assertContentEquals(key, p.a.transfer.sending.getValue(id).key)
        p.a.bring(id, p.b)
        awaitUntil("whole") { p.a.state(id) == "COMPLETE" }
        assertContentEquals(content, p.b.files.contents[p.b.runtime.openableFile(p.chatB, id)])
    }

    @Test
    fun withoutRoomTheSenderIsNotAskedBeforeThereIsSome() = runTest(timeout = 10.minutes) {
        val p = linked(167)
        val id = offered(p)
        p.b.hasRoom = false
        p.b.runtime.acceptFile(p.chatB, id)
        advanceTimeBy(VoiceParts.EXPIRY_CHECK_MS + 1)
        assertEquals("WANTED" to "OFFERED", p.b.state(id) to p.a.state(id))
        assertTrue(p.b.transfer.receiving.isEmpty())

        p.b.hasRoom = true
        awaitUntil("asked", maxMs = VoiceParts.EXPIRY_CHECK_MS + 60_000) { id in p.a.transfer.sending }
        assertTrue(id in p.b.transfer.receiving)
        val asked = p.b.file(id)?.event_version
        advanceTimeBy(2 * VoiceParts.EXPIRY_CHECK_MS)
        assertEquals(asked, p.b.file(id)?.event_version, "once")
    }

    @Test
    fun after72HoursItIsOverOnBothSidesAndSendAgainOffersItAnew() = runTest(timeout = 10.minutes) {
        val p = linked(168)
        val id = offered(p, caption = "read this")
        wanted(p, id)
        p.a.bring(id, p.b, chunks = 32)
        val old = p.a.transfer.sending.getValue(id)
        check(!p.a.sendAgain(p.chatA, id)) { "its offer stands" }

        later(p, VoiceParts.PERIOD_MS)
        awaitUntil("over") { p.a.state(id) == "EXPIRED" && p.b.state(id) == "EXPIRED" }
        assertTrue(p.a.transfer.sending.isEmpty() && p.b.transfer.receiving.isEmpty())
        awaitUntil("what came is gone") { p.b.stored() == 0 }
        p.b.runtime.acceptFile(p.chatB, id)
        assertEquals("EXPIRED", p.b.state(id))

        assertTrue(p.a.sendAgain(p.chatA, id))
        awaitUntil("offered anew", maxMs = 60_000) { p.b.state(id) == "OFFERED" && p.a.status(id) == "DELIVERED" }
        wanted(p, id)
        assertFalse(old.key.contentEquals(p.a.transfer.sending.getValue(id).key), "another offer, another key")
        p.a.bring(id, p.b)
        awaitUntil("whole") { p.a.state(id) == "COMPLETE" }
        assertEquals(listOf("read this"), p.b.texts(p.chatB), "one message")
    }

    /** B had the first offer, and A never heard so. B's ack of it is on its way before the second offer. */
    @Test
    fun anAckOfTheFirstOfferSaysNothingAboutTheSecond() = runTest(timeout = 10.minutes) {
        val p = linked(176)
        val id = p.a.sendFile(p.chatA)
        awaitUntil("the offer", stepMs = 10) { p.b.state(id) == "OFFERED" }
        p.air.setInRange("A", "B", false)
        later(p, VoiceParts.PERIOD_MS)
        assertEquals("FAILED", p.a.status(id))
        assertEquals("EXPIRED", p.b.state(id))
        repeat(40) { p.a.send(p.chatA, "text $it") }
        assertTrue(p.a.sendAgain(p.chatA, id))

        p.air.impairment = Impairment(writeDelayMs = 60)
        p.air.setInRange("A", "B", true)
        awaitUntil("offered anew", maxMs = 10 * 60_000, stepMs = 50) {
            val there = p.b.state(id) == "OFFERED"
            if (!there) assertTrue(p.a.status(id) in setOf("QUEUED", "SENDING", "SENT"), "${p.a.status(id)}, and B has no offer")
            there
        }
        awaitUntil("Delivered") { p.a.status(id) == "DELIVERED" }
        settled(p)
    }

    @Test
    fun sendAgainOfAWaitingOfferGoesAtOnceAndIsTheSameOffer() = runTest(timeout = 10.minutes) { sendAgainOfAWaitingOffer(178) }

    private suspend fun TestScope.sendAgainOfAWaitingOffer(seed: Long) {
        // The handshakes too: a missed ack makes A ask for a new session, and with one everything goes again at once.
        val session = setOf(PacketType.NoiseHandshake, PacketType.NoiseTransport)
        var deaf = false
        val p = linked(seed, wrapA = { router ->
            object : MeshRouter by router {
                override val received = router.received.filter { !deaf || it.type !in session }
            }
        })
        advanceTimeBy(5_000)
        deaf = true
        val id = p.a.sendFile(p.chatA)
        val before = assertNotNull(p.a.file(id))
        // Its acks are lost. After the first missed one, and after a link that dropped, the next try comes within 5 s; one that waits longer
        // with a session is past the second: 15 s or more, so 9 s from here at least.
        var waits = 0
        awaitUntil("it waits long", stepMs = 100) {
            waits = if (p.a.status(id) == "QUEUED" && p.a.runtime.nearby.value.isNotEmpty() && p.b.runtime.nearby.value.isNotEmpty()) waits + 1 else 0
            waits > 55
        }
        deaf = false
        assertTrue(p.a.sendAgain(p.chatA, id))
        awaitUntil("Delivered", maxMs = 3_000) { p.a.status(id) == "DELIVERED" }
        assertEquals("OFFERED", p.b.state(id))
        val after = assertNotNull(p.a.file(id))
        assertContentEquals(before.offer_event, after.offer_event)
        assertContentEquals(before.file_key, p.b.file(id)?.file_key)
        assertEquals(before.offer to before.expires_at, after.offer to after.expires_at)
        assertFalse(p.a.sendAgain(p.chatA, id), "it stands")
        settled(p)
    }

    @Test
    fun anOfferThatNeverArrivedFailsAfter72Hours() = runTest(timeout = 10.minutes) {
        val p = linked(175)
        p.air.setInRange("A", "B", false)
        val id = p.a.sendFile(p.chatA)
        later(p, VoiceParts.PERIOD_MS)
        assertEquals("EXPIRED" to "FAILED", p.a.state(id) to p.a.status(id))
        p.air.setInRange("A", "B", true)
        p.a.send(p.chatA, "a text")
        awaitUntil("the text", maxMs = 5 * 60_000) { "a text" in p.b.received() }
        assertNull(p.b.file(id))
        assertTrue(p.a.sendAgain(p.chatA, id))
        awaitUntil("the offer after all") { p.b.state(id) == "OFFERED" }
    }

    @Test
    fun anAcceptOfAnOfferThatIsOverIsAnsweredWithItsEnd() = runTest(timeout = 10.minutes) {
        val p = linked(169)
        // The offer takes most of the 72 h, and B counts them from there.
        p.air.setInRange("A", "B", false)
        val id = p.a.sendFile(p.chatA)
        later(p, VoiceParts.PERIOD_MS - 60 * 60_000)
        p.air.setInRange("A", "B", true)
        awaitUntil("the offer", maxMs = 5 * 60_000) { p.b.state(id) == "OFFERED" }
        later(p, 60 * 60_000)
        assertEquals("EXPIRED" to "OFFERED", p.a.state(id) to p.b.state(id))

        p.b.runtime.acceptFile(p.chatB, id)
        assertEquals("WANTED", p.b.state(id))
        awaitUntil("told", maxMs = 60_000) { p.b.state(id) == "EXPIRED" }
        assertTrue(p.a.transfer.sending.isEmpty() && p.b.transfer.receiving.isEmpty())
    }

    @Test
    fun aFileThatIsWholeAlreadyIsNotSentTwice() = runTest(timeout = 10.minutes) {
        val p = linked(170)
        val id = offered(p)
        wanted(p, id)
        // B has it whole, and A hears of it only after its own end of the offer.
        p.air.setInRange("A", "B", false)
        p.a.bring(id, p.b)
        assertEquals("COMPLETE", p.b.state(id))
        later(p, VoiceParts.PERIOD_MS)
        assertEquals("EXPIRED", p.a.state(id))
        assertTrue(p.a.sendAgain(p.chatA, id))
        p.air.setInRange("A", "B", true)

        awaitUntil("A knows it is there", maxMs = 5 * 60_000) { p.a.state(id) == "COMPLETE" }
        assertEquals("COMPLETE", p.b.state(id))
        assertNotNull(p.b.runtime.openableFile(p.chatB, id))
        assertEquals(1, p.b.stored())
    }

    @Test
    fun aFileThatDoesNotMatchItsOfferIsDroppedAndCanBeAskedForAgain() = runTest(timeout = 10.minutes) {
        val p = linked(171)
        val id = offered(p)
        wanted(p, id)
        p.a.bring(id, p.b) { bytes -> bytes.also { it[70_000] = (it[70_000] + 1).toByte() } }

        assertEquals("BROKEN", p.b.state(id))
        assertNull(p.b.runtime.openableFile(p.chatB, id))
        awaitUntil("gone from the disk") { p.b.stored() == 0 }
        awaitUntil("A stops") { p.a.state(id) == "CANCELLED" && p.a.transfer.sending.isEmpty() }

        wanted(p, id)
        p.a.bring(id, p.b)
        awaitUntil("whole") { p.a.state(id) == "COMPLETE" }
    }

    @Test
    fun aFileDeletedOnOnePhoneStopsOnTheOther() = runTest(timeout = 10.minutes) {
        val p = linked(172)
        val (offered, going, taken, gone) = List(4) { offered(p) }
        for (id in listOf(going, taken, gone)) wanted(p, id)
        p.a.bring(going, p.b, chunks = 32)

        p.a.runtime.deleteMessages(listOf(offered, going), forEveryone = false)
        p.b.runtime.deleteMessages(listOf(taken), forEveryone = false)
        assertIs<DeleteMessagesResult.Committed>(p.a.runtime.deleteMessages(listOf(gone), forEveryone = true))
        assertTrue(p.a.transfer.sending.keys == setOf(taken) && taken !in p.b.transfer.receiving, "at once on the phone that deletes")

        awaitUntil("the offers of A are over") { p.b.state(offered) == "EXPIRED" && p.b.state(going) == "EXPIRED" }
        awaitUntil("B took one no more") { p.a.state(taken) == "CANCELLED" }
        awaitUntil("deleted for everyone") { p.b.file(gone) == null }
        assertTrue(p.a.transfer.sending.isEmpty() && p.b.transfer.receiving.isEmpty())
        awaitUntil("nothing of them on the disks") { p.a.stored() == 1 && p.b.stored() == 0 }
        settled(p)
    }

    /** The row of a file that is not the peer's stays, and so its bytes go on. */
    @Test
    fun aPeerCannotStopAFileByDeletingWhatIsNotItsOwn() = runTest(timeout = 10.minutes) {
        val p = linked(177)
        val id = offered(p)
        wanted(p, id)
        val event = MessageId(5, 5)
        p.b.queueByHand(p.a, event, "DELETE", InnerPayload.encode(InnerPayload.Delete(event, listOf(id))))
        p.b.kill()
        p.b.start()
        settled(p)
        assertEquals("WANTED", p.a.state(id))
        assertTrue(id in p.a.transfer.sending)
    }

    @Test
    fun anOfferTakenBackBeforeItWentIsNeverSeen() = runTest(timeout = 10.minutes) {
        val p = linked(173)
        p.air.setInRange("A", "B", false)
        advanceTimeBy(60_000)
        val id = p.a.sendFile(p.chatA)
        p.a.runtime.cancelFile(p.chatA, id)
        assertEquals("CANCELLED" to "FAILED", p.a.state(id) to p.a.status(id))
        p.air.setInRange("A", "B", true)
        p.a.send(p.chatA, "a text")
        awaitUntil("the text", maxMs = 5 * 60_000) { "a text" in p.b.received() }
        advanceTimeBy(60_000)
        assertNull(p.b.file(id))

        assertTrue(p.a.sendAgain(p.chatA, id))
        awaitUntil("offered after all") { p.b.state(id) == "OFFERED" }
    }

    @Test
    fun anOfferAndItsAnswersGoOverARelayThatTakesNoFilesItself() = runTest(timeout = 10.minutes) {
        val p = linked(188)
        val relay = SimNode("C", p.air, this, 188 * 31 + 3, capabilities = noFiles)
        relay.start()
        awaitUntil("C knows both", maxMs = 60_000) { relay.runtime.nearby.value.size == 2 }
        p.air.setInRange("A", "B", false)
        advanceTimeBy(30_000)

        val id = p.a.sendFile(p.chatA)
        awaitUntil("the offer over C", maxMs = 5 * 60_000) { p.b.state(id) == "OFFERED" }
        p.b.runtime.acceptFile(p.chatB, id)
        awaitUntil("the accept over C", maxMs = 5 * 60_000) { p.a.state(id) == "WANTED" }
        p.b.runtime.cancelFile(p.chatB, id)
        awaitUntil("the cancel over C", maxMs = 5 * 60_000) { p.a.state(id) == "CANCELLED" }
        runCurrent()
        assertNull(relay.file(id))
    }
}
