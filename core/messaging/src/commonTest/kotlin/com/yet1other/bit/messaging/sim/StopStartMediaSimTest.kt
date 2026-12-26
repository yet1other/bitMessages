package com.yet1other.bit.messaging.sim

import com.yet1other.bit.domain.photo.Photo
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.messaging.SendFileResult
import com.yet1other.bit.testing.Impairment
import com.yet1other.bit.testing.SimAir
import com.yet1other.bit.transport.BulkSendResult
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** `MeshRuntime.stop()` against what came after it was written: photos, voice notes, files, blocks and the emergency wipe. [StopStartSimTest] has the texts. */
@OptIn(ExperimentalCoroutinesApi::class)
class StopStartMediaSimTest {
    private val content = Random(2).nextBytes(400 * 1_024)

    private class Tap(private val real: LinkManager) : LinkManager by real {
        var frames = 0
            private set

        override fun sendBulk(link: LinkId, frame: ByteArray, onWritten: (() -> Unit)?): BulkSendResult =
            real.sendBulk(link, frame, onWritten).also { if (it == BulkSendResult.Queued) frames++ }
    }

    private class Phones(val air: SimAir, val a: SimNode, val b: SimNode, val chatA: Long, val chatB: Long) {
        val both = listOf(a, b)
    }

    private suspend fun TestScope.phones(seed: Long): Phones {
        val air = SimAir(backgroundScope, seed) { testScheduler.currentTime }
        // The link manager is one for all runs of a process, so is its count.
        val a = SimNode("A", air, this, seed * 31 + 1, movesFiles = true, wrapLinks = ::Tap).also { it.start() }
        val b = SimNode("B", air, this, seed * 31 + 2, movesFiles = true, wrapLinks = ::Tap).also { it.start() }
        near(a, b)
        return Phones(air, a, b, a.chatWith(b), b.chatWith(a))
    }

    private suspend fun TestScope.near(a: SimNode, b: SimNode) = awaitUntil("a session both ways", maxMs = 2 * 60_000) {
        a.runtime.nearby.value.isNotEmpty() && b.runtime.nearby.value.isNotEmpty()
    }

    private suspend fun SimNode.offer(chat: Long): MessageId {
        files.contents["/tmp/a.pdf"] = content
        return assertIs<SendFileResult.Committed>(runtime.sendFile(chat, "/tmp/a.pdf", "a.pdf", "")).id
    }

    private fun photo(size: Int) = Photo(jpegOf(size), 24, 16, "LEHV6nWB2yk8")

    private suspend fun SimNode.statuses(chat: Long) = chatRows(chat).map { it.status }

    /** A text, a photo and a file of A are on the way when [stopped] stops; after its start each is on B once, the file from where it was. */
    private fun everythingArrivesOnce(seed: Long, stopped: (Phones) -> SimNode) = runTest(timeout = 10.minutes) {
        val p = phones(seed)
        p.air.impairment = Impairment(writeDelayMs = 20)
        val file = p.a.offer(p.chatA)
        awaitUntil("the offer", stepMs = 20) { p.b.file(file)?.state == "OFFERED" }
        p.b.runtime.acceptFile(p.chatB, file)
        awaitUntil("a part of the file", stepMs = 50) { assertNotNull(p.b.file(file)).next_chunk >= 100 }
        val photo = photo(60_000)
        val photoId = p.a.sendPhotos(p.chatA, listOf(photo)).single()
        val text = p.a.send(p.chatA, "behind the file")
        advanceTimeBy(200)
        assertTrue(p.b.mediaState(photoId) != "COMPLETE", "the stop comes in the middle of it")

        val node = stopped(p)
        node.runtime.stop()
        assertEquals(emptySet(), node.runtime.movingFiles.value)
        assertFalse(node.runtime.delivering.value)
        assertFalse("SENDING" in node.statuses(if (node === p.a) p.chatA else p.chatB))
        val had = assertNotNull(p.b.file(file)).next_chunk
        advanceTimeBy(60_000)
        assertTrue(had < content.size / 1_024, "it had all of it")
        assertTrue(assertNotNull(p.b.file(file)).next_chunk < content.size / 1_024, "it went on without a mesh")

        node.runtime.start()
        awaitUntil("the text and the photo", maxMs = 5 * 60_000) { listOf(text, photoId).all { p.a.status(it) == "DELIVERED" } }
        awaitUntil("the file", maxMs = 10 * 60_000) { p.both.all { it.file(file)?.state == "COMPLETE" } }
        assertContentEquals(photo.jpeg, p.b.mediaContent(photoId))
        assertContentEquals(content, p.b.files.contents[p.b.runtime.openableFile(p.chatB, file)])
        assertEquals(3, p.b.chatRows(p.chatB).size, "each once")
        val sent = (p.a.links as Tap).frames
        assertTrue(sent in 400..400 + 3 * 16, "the file went on from its next part: $sent")
        advanceTimeBy(60_000)
        assertEquals(sent, (p.a.links as Tap).frames)
        assertTrue(p.both.all { it.runtime.movingFiles.value.isEmpty() })
    }

    @Test
    fun aStopOfTheSenderInTheMiddleLosesNothing() = everythingArrivesOnce(301) { it.a }

    @Test
    fun aStopOfTheReceiverInTheMiddleLosesNothing() = everythingArrivesOnce(302) { it.b }

    @Test
    fun aFileComesOverTwentyStops() = runTest(timeout = 10.minutes) {
        val p = phones(303)
        val file = p.a.offer(p.chatA)
        awaitUntil("the offer", stepMs = 20) { p.b.file(file)?.state == "OFFERED" }
        p.b.runtime.acceptFile(p.chatB, file)
        repeat(20) { round ->
            val node = if (round % 2 == 0) p.a else p.b
            val from = assertNotNull(p.b.file(file)).next_chunk
            awaitUntil("round $round goes on", stepMs = 50, maxMs = 3 * 60_000) { p.b.file(file)!!.let { it.next_chunk > from || it.state == "COMPLETE" } }
            p.a.send(p.chatA, "text $round")
            node.runtime.stop()
            node.runtime.start()
            near(p.a, p.b)
        }
        awaitUntil("the file", maxMs = 10 * 60_000) { p.both.all { it.file(file)?.state == "COMPLETE" } }
        assertContentEquals(content, p.b.files.contents[p.b.runtime.openableFile(p.chatB, file)])
        awaitUntil("the texts", maxMs = 5 * 60_000) { p.a.sentStatus().filterKeys { it.startsWith("text") }.values.all { it == "DELIVERED" } }
        assertEquals((0 until 20).map { "text $it" }.sorted(), p.b.received().filter { it.startsWith("text") }.sorted())
    }

    @Test
    fun whatIsSentWhileStoppedWaitsAndGoesAfterTheStart() = runTest(timeout = 10.minutes) {
        val p = phones(304)
        p.a.runtime.stop()
        p.a.sendPhotos(p.chatA, List(2) { photo(9_000) })
        p.a.sendVoice(p.chatA, byteArrayOf(2, 1, 2), durationMs = 20)
        val file = p.a.offer(p.chatA)
        p.a.send(p.chatA, "text")
        assertEquals(List(5) { "QUEUED" }, p.a.statuses(p.chatA))
        advanceTimeBy(60_000)
        assertEquals(0, p.b.chatRows(p.chatB).size)

        p.a.runtime.start()
        awaitUntil("all there", maxMs = 5 * 60_000) { p.a.statuses(p.chatA).all { it == "DELIVERED" } }
        assertEquals(5, p.b.chatRows(p.chatB).size)
        assertEquals("OFFERED", p.b.file(file)?.state)
    }

    /** Between the stop's word to the radio and its end a photo and a file still find a peer in reach. */
    @Test
    fun nothingSentDuringTheStopStaysSending() = runTest(timeout = 10.minutes) {
        val p = phones(305)
        p.air.impairment = Impairment(writeDelayMs = 60)
        repeat(8) { p.a.send(p.chatA, "text $it") }
        val stop = launch(start = CoroutineStart.UNDISPATCHED) { p.a.runtime.stop() }
        for (step in 0 until 12) {
            when (step % 3) {
                0 -> p.a.sendPhotos(p.chatA, listOf(photo(9_000)))
                1 -> p.a.offer(p.chatA)
                else -> p.a.send(p.chatA, "during $step")
            }
            advanceTimeBy(200)
        }
        stop.join()
        assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value)
        assertFalse("SENDING" in p.a.statuses(p.chatA), "${p.a.statuses(p.chatA)}")

        p.air.impairment = Impairment()
        p.a.runtime.start()
        awaitUntil("all there", maxMs = 5 * 60_000) { p.a.statuses(p.chatA).all { it == "DELIVERED" } }
        assertEquals(20, p.b.chatRows(p.chatB).size, "each once")
    }

    @Test
    fun aBlockMadeWhileStoppedHoldsAfterTheStart() = runTest(timeout = 10.minutes) {
        val p = phones(306)
        p.a.runtime.stop()
        p.b.send(p.chatB, "from the blocked one")
        assertTrue(p.a.runtime.block(p.b.self))
        p.a.runtime.start()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(emptyList(), p.a.received())
        assertEquals(emptySet(), p.a.runtime.nearby.value)

        p.a.runtime.stop()
        assertTrue(p.a.runtime.unblock(p.b.self))
        p.a.runtime.start()
        near(p.a, p.b)
        p.a.send(p.chatA, "again")
        awaitUntil("delivered", maxMs = 2 * 60_000) { p.a.sentStatus()["again"] == "DELIVERED" }
    }

    /** The wipe sealed the database: a stop still returns with the radio off, and a start brings nothing back. */
    @Test
    fun aStopAfterTheWipeSealedTheDatabaseReturnsAndNoStartComesBack() = runTest(timeout = 10.minutes) {
        for (seal in listOf("before the stop", "in the stop", "before a start")) {
            val p = phones(310 + seal.length.toLong())
            p.air.impairment = Impairment(writeDelayMs = 60)
            repeat(10) { p.a.send(p.chatA, "text $it") }
            if (seal == "before the stop") p.a.wipeGate.seal()
            val before = testScheduler.currentTime
            val stop = launch(start = CoroutineStart.UNDISPATCHED) { p.a.runtime.stop() }
            if (seal == "in the stop") {
                advanceTimeBy(500)
                p.a.wipeGate.seal()
            }
            stop.join()
            assertTrue(testScheduler.currentTime - before <= 2_300, "$seal: ${testScheduler.currentTime - before} ms")
            assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value, seal)
            assertEquals(emptySet(), p.a.sessions.established.value, seal)
            p.a.wipeGate.seal()

            repeat(2) {
                p.a.runtime.start()
                advanceTimeBy(60_000)
                assertEquals(0, p.air.openConnections(), seal)
                assertFalse(p.a.links.state.value.running, seal)
                assertTrue(p.a.runtime.mode.value != RuntimeMode.Foreground, seal)
                p.a.runtime.stop()
                assertEquals(RuntimeMode.Stopped, p.a.runtime.mode.value, seal)
            }
            p.both.forEach { it.kill() }
        }
    }
}
