package com.yet1other.bit.data.live

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.toHex
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.data.peer.PeerRetention
import com.yet1other.bit.database.PeersByIds
import com.yet1other.bit.database.live.LiveDao
import com.yet1other.bit.database.live.LiveKind
import com.yet1other.bit.database.live.NewLiveEntry
import com.yet1other.bit.database.peer.PeerDao
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatNote
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.live.LiveArea
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private class FakeLiveSource : LiveSource {
    override val events = MutableSharedFlow<LiveEvent>(extraBufferCapacity = 16)
    val sent = mutableListOf<LiveOutgoing>()
    var accepts = true

    override suspend fun broadcast(message: LiveOutgoing): Boolean {
        if (accepts) sent += message
        return accepts
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultLiveAreaRepositoryTest {

    private val dao = FakeLiveDao()
    private val settings = FakeSettingDao()
    private val source = FakeLiveSource()
    private var now = 1_000_000L
    private var nextId = 0
    private val alex = LiveSender(ByteArray(16) { 0xB7.toByte() }, "Alex")

    private fun TestScope.newRepository(): DefaultLiveAreaRepository = DefaultLiveAreaRepository(
        live = dao,
        source = source,
        retention = LiveRetention(dao, settings),
        strangers = PeerRetention(NoPeers, NoMessaging(), FakeSettingDao()),
        wall = WallClock { now },
        random = RandomBytes { size -> ByteArray(size) { (++nextId).toByte() } },
        dispatchers = AppDispatchers(default = StandardTestDispatcher(testScheduler)),
    )

    /** Every repository a test made; [liveTest] closes them all. */
    private val made = mutableListOf<DefaultLiveAreaRepository>()

    private fun TestScope.repository(): DefaultLiveAreaRepository = newRepository().also { made += it }

    private fun TestScope.started(): DefaultLiveAreaRepository = repository().also {
        it.start()
        it.start()
        runCurrent()
    }

    /**
     * Runs [block] and always stops every repository it made. This is what keeps a failed assertion a failure: the
     * repository's scope is not the test's, so after the body ends runTest's final advanceUntilIdle would run its
     * sweep and mark loops forever in virtual time, past the timeout (checked: without the close, mutant B hangs
     * 10 min). The timeout covers a body that waits on something that never comes.
     */
    private fun liveTest(history: LiveHistory? = null, block: suspend TestScope.() -> Unit) =
        runTest(timeout = 10.seconds) {
            if (history != null) settings.put(LiveRetention.KEY, history.value)
            try {
                block()
            } finally {
                made.forEach { it.close() }
            }
        }

    /** [liveTest] with one started repository. */
    private fun live(history: LiveHistory? = null, block: suspend TestScope.(DefaultLiveAreaRepository) -> Unit) =
        liveTest(history) { block(started()) }

    private fun id(n: Int) = ByteArray(16) { n.toByte() }

    private fun TestScope.receive(packet: LiveEvent.Received) {
        assertTrue(source.events.tryEmit(packet))
        runCurrent()
    }

    private fun TestScope.area(count: Int) {
        assertTrue(source.events.tryEmit(LiveEvent.AreaChanged(count)))
        runCurrent()
    }

    @Test
    fun aReceivedMessageIsInTheHistoryWithItsAuthor() = live { repository ->
        area(1)

        receive(LiveEvent.Message(alex, id(1), "power bank?", replyTo = id(9), sentAtMs = now - 5))

        val entry = assertIs<ChatMessage>(repository.lines().first().single())
        assertEquals("Alex" to "B7B7", entry.author?.name?.let { it.nickname to it.code })
        assertEquals("power bank?", entry.text)
        assertEquals(MessageKey(id(9).toHex()), entry.replyTo?.key)
        assertEquals(Instant.fromEpochMilliseconds(now - 5), entry.at)
    }

    @Test
    fun aMessageFromTheFutureSortsAtReceiveTime() = live { repository ->
        area(1)

        receive(LiveEvent.Message(alex, id(1), "hi", replyTo = null, sentAtMs = now + 60_000))

        assertEquals(Instant.fromEpochMilliseconds(now), repository.lines().first().single().at)
    }

    @Test
    fun aDuplicateOrInvalidPacketIsDropped() = live { repository ->
        area(1)

        receive(LiveEvent.Message(alex, id(1), "hi", null, now))
        receive(LiveEvent.Message(alex, id(1), "hi again", null, now))
        receive(LiveEvent.Message(alex, id(2), "a".repeat(501), null, now))
        receive(LiveEvent.Message(alex, id(3), "  ", null, now))
        receive(LiveEvent.Message(LiveSender(ByteArray(8), "Short"), id(4), "hi", null, now))

        assertEquals(listOf("hi"), repository.lines().first().map { (it as ChatMessage).text })
    }

    @Test
    fun joinedAndYouLeftAreLines() = live { repository ->
        area(2)
        receive(LiveEvent.Joined(alex))
        now += 1
        area(0)

        val entries = repository.lines().first()
        assertEquals("Alex", assertIs<ChatNote.Joined>(entries[0]).peer.nickname)
        assertEquals(Instant.fromEpochMilliseconds(now), assertIs<ChatNote.YouLeft>(entries[1]).at)
    }

    @Test
    fun aSendIsBroadcastThenKeptAsYours() = live { repository ->
        area(1)
        receive(LiveEvent.Message(alex, id(100), "power bank?", null, now))
        now += 1

        assertEquals(SendResult.Committed, repository.sendText("  tent 4 ", MessageKey(id(100).toHex())))

        val outgoing = source.sent.single()
        assertEquals("tent 4", outgoing.text)
        assertContentEquals(id(100), outgoing.replyTo)
        val mine = assertIs<ChatMessage>(repository.lines().first().last())
        assertEquals(null, mine.author)
        assertEquals(MessageKey(outgoing.messageId.toHex()), mine.key)
        assertEquals(MessageKey(id(100).toHex()), mine.replyTo?.key)
    }

    @Test
    fun anInvalidTextIsNotKeptAndOneThatNobodyTookIs() = live { repository ->
        assertEquals(SendResult.OutOfArea, repository.sendText("hi", null))
        area(1)
        assertEquals(SendResult.Invalid, repository.sendText(" ", null))
        assertEquals(SendResult.Invalid, repository.sendText("я".repeat(251), null))
        source.accepts = false
        // The last link is lost; the area counts its peer for 10 s more.
        assertEquals(SendResult.OutOfArea, repository.sendText("hi", null), "no link took it")
        assertEquals(LiveArea(1), repository.area.first())

        assertEquals(listOf("hi" to true, "hi" to true), repository.lines().first().map { (it as ChatMessage).text to it.notSent })
    }

    @Test
    fun startReturnsSubscribedToTheSource() = liveTest {
        repository().start()

        assertEquals(1, source.events.subscriptionCount.value, "subscribed before start() returned")
    }

    @Test
    fun aPeersFirstMessageRightAfterEnteringAnAreaSurvivesTheClear() = live { repository ->
        area(1)
        receive(LiveEvent.Message(alex, id(1), "old area", null, now))
        area(0)
        now += LiveRetention.CLEAR_AFTER_OUT_MS + 1

        // The link comes up and the peer sends at once: both are queued before the recorder runs.
        assertTrue(source.events.tryEmit(LiveEvent.AreaChanged(1)))
        assertTrue(source.events.tryEmit(LiveEvent.Message(alex, id(2), "first in the new area", null, now)))
        runCurrent()

        assertEquals(listOf("first in the new area"), repository.lines().first().map { (it as ChatMessage).text })
    }

    @Test
    fun theAreaCountComesFromTheSource() = live { repository ->
        area(4)

        assertEquals(LiveArea(4), repository.area.first())
    }

    @Test
    fun aShortGapKeepsTheHistory() = live { repository ->
        area(1)
        receive(LiveEvent.Message(alex, id(1), "before the gap", null, now))
        area(0)
        now += 20_000
        area(1)

        assertEquals(2, repository.lines().first().size, "the message and the left line")
    }

    @Test
    fun enteringAnAreaAfterMoreThan5MinutesOutClearsTheOldHistoryByDefault() = live { repository ->
        area(1)
        receive(LiveEvent.Message(alex, id(1), "old area", null, now))
        area(0)
        assertEquals(2, repository.lines().first().size, "readable while out of the area")

        now += LiveRetention.CLEAR_AFTER_OUT_MS + 1
        area(1)
        receive(LiveEvent.Message(alex, id(2), "new area", null, now))

        assertEquals(listOf("new area"), repository.lines().first().map { (it as ChatMessage).text })
    }

    @Test
    fun oneDayKeepsTheHistoryAcrossAreasAndTheSweepDropsOldRows() = live(LiveHistory.OneDay) { repository ->
        area(1)
        receive(LiveEvent.Message(alex, id(1), "old", null, now))
        area(0)
        now += LiveRetention.CLEAR_AFTER_OUT_MS + 1
        area(1)
        assertEquals(2, repository.lines().first().size, "the message and the left line are still there")

        now += LiveRetention.KEEP_MS + 1
        advanceTimeBy(LiveRetention.SWEEP_EVERY_MS + 1)

        assertEquals(emptyList(), repository.lines().first())
    }

    /** A full disk: neither sweep ends the app or stops the other one, and the next one tries again. */
    @Test
    fun aSweepThatFailsIsTriedAgain() = liveTest {
        val tried = mutableListOf<String>()
        var broken = true
        fun sweeps(name: String) {
            tried += name
            if (broken) throw IllegalStateException("disk full")
        }
        val rows = object : LiveDao by dao {
            override suspend fun deleteBefore(cutMs: Long) = sweeps("Live")
        }
        val peers = object : PeerDao by NoPeers {
            override suspend fun deleteUntouched(seenBeforeMs: Long, stays: (PeersByIds) -> Boolean) = 0.also { sweeps("strangers") }
        }
        val marks = FakeSettingDao().apply { put(PeerRetention.LAST_KEY, "$now") }
        val repository = DefaultLiveAreaRepository(
            rows, source, LiveRetention(rows, settings), PeerRetention(peers, NoMessaging(), marks), WallClock { now },
            RandomBytes { ByteArray(it) }, AppDispatchers(default = StandardTestDispatcher(testScheduler)),
        ).also { made += it }

        repository.start()
        runCurrent()
        assertEquals(listOf("Live", "strangers"), tried)
        broken = false
        advanceTimeBy(LiveRetention.SWEEP_EVERY_MS + 1)
        assertEquals(listOf("Live", "strangers", "Live", "strangers"), tried)
    }

    @Test
    fun aRowOlderThanOneDayIsNotReadBeforeTheNextSweep() = live(LiveHistory.OneDay) { repository ->
        area(1)
        receive(LiveEvent.Message(alex, id(1), "old", null, now))
        now += 1
        receive(LiveEvent.Message(alex, id(2), "newer", null, now))

        now += LiveRetention.KEEP_MS
        assertEquals(listOf("newer"), repository.lines().first().map { (it as ChatMessage).text })
        assertEquals(2, dao.rows.value.size, "still stored: the sweep runs every 6 h")
    }

    @Test
    fun anOpenListDropsARowWhenItReachesOneDay() = liveTest {
        // Not started: no sweep deletes the row, so only the read-time limit can drop it.
        val repository = repository()
        dao.insert(NewLiveEntry(id(1), alex.fingerprint, "Alex", LiveKind.TEXT, "old", null, now, now), seenAtMs = now)
        val seen = mutableListOf<Int>()
        val job = backgroundScope.launch { repository.lines().collect { seen += it.size } }
        runCurrent()

        now += LiveRetention.KEEP_MS + 1
        advanceTimeBy(LiveRetention.KEEP_MS + 2)

        assertEquals(listOf(1, 0), seen)
        job.cancel()
    }

    @Test
    fun aReplayAfterTheHistoryWasClearedIsNotShownAgainFor30Minutes() = live { repository ->
        area(1)
        receive(LiveEvent.Message(alex, id(1), "once", null, now))
        area(0)
        now += LiveRetention.CLEAR_AFTER_OUT_MS + 1
        area(1)
        assertEquals(emptyList(), repository.lines().first(), "cleared on entering an area again")

        now += 9 * 60 * 1000
        receive(LiveEvent.Message(alex, id(1), "once", null, now))
        assertEquals(emptyList(), repository.lines().first(), "the replay is dropped")

        now += LiveRetention.SWEEP_EVERY_MS
        advanceTimeBy(LiveRetention.SWEEP_EVERY_MS + 1)
        receive(LiveEvent.Message(alex, id(1), "once", null, now))
        assertEquals(1, repository.lines().first().size, "forgotten after the 30 min, by the next sweep")
    }

    @Test
    fun receivedTextAndNicknamesAreMadeSafeToShow() = live { repository ->
        area(1)
        val spoof = LiveSender(alex.fingerprint, "Al\u200Bex\u202E\u0007 \uFF033F2A")
        receive(LiveEvent.Message(spoof, id(1), "  hi\u202Ethere\u0000 ", null, now))
        receive(LiveEvent.Message(alex, id(2), " \t\n ", null, now))
        receive(LiveEvent.Joined(LiveSender(alex.fingerprint, "\u202E")))

        receive(LiveEvent.Message(LiveSender(alex.fingerprint, "C#"), id(3), "\uFF23\uFF03 #3F2A", null, now))

        val entries = repository.lines().first()
        val message = assertIs<ChatMessage>(entries[0])
        assertEquals("hithere", message.text)
        assertEquals("Alex", message.author?.nickname)
        assertEquals(null, assertIs<ChatNote.Joined>(entries[1]).peer.nickname, "nothing visible: no name, the screen shows the code")
        val third = assertIs<ChatMessage>(entries[2])
        assertEquals("C" to "\uFF23\uFF03 #3F2A", third.author?.nickname to third.text, "the rules of a name are not those of a text")
        assertEquals(3, entries.size, "whitespace-only text is dropped")
    }

    @Test
    fun nothingIsRecordedBeforeTheStart() = liveTest {
        val repository = repository()
        runCurrent()
        source.events.tryEmit(LiveEvent.AreaChanged(1))
        source.events.tryEmit(LiveEvent.Message(alex, id(1), "early", null, now))
        runCurrent()
        assertEquals(emptyList(), repository.lines().first())
    }

    /** Stops [before] and starts a new repository over the same database, as an app restart does. */
    private fun TestScope.restart(before: DefaultLiveAreaRepository): DefaultLiveAreaRepository {
        before.close()
        return started()
    }

    @Test
    fun aRestartInAQuietAreaKeepsTheHistory() = live { first ->
        area(1)
        receive(LiveEvent.Message(alex, id(1), "the last message", null, now))
        now += 10 * 60 * 1000
        advanceTimeBy(10 * 60 * 1000 + 1)

        val second = restart(first)
        area(1)

        assertEquals(1, second.lines().first().size, "never left: the in-area mark is a minute old at most")
    }

    @Test
    fun leftTenMinutesBeforeARestartThenReEntryClears() = live { first ->
        area(1)
        receive(LiveEvent.Message(alex, id(1), "old area", null, now))
        area(0)
        now += 10 * 60 * 1000

        val second = restart(first)
        area(1)

        assertEquals(emptyList(), second.lines().first())
    }

    @Test
    fun leftTwoMinutesBeforeARestartThenReEntryKeeps() = live { first ->
        area(1)
        receive(LiveEvent.Message(alex, id(1), "same area", null, now))
        area(0)
        now += 2 * 60 * 1000

        val second = restart(first)
        area(1)

        assertEquals(2, second.lines().first().size, "the message and the left line")
    }

    private val nino = LiveSender(ByteArray(16) { 0xC1.toByte() }, "Nino")

    private fun peerOf(sender: LiveSender) = PeerId.of(sender.fingerprint.copyOf(PeerId.SIZE))

    private fun TestScope.comes(sender: LiveSender, count: Int) {
        area(count)
        receive(LiveEvent.Joined(sender))
    }

    private fun TestScope.stopOf(vararg here: LiveSender) = here.forEachIndexed { index, sender ->
        assertTrue(source.events.tryEmit(LiveEvent.AreaChanged(here.size - 1 - index, stopped = peerOf(sender))))
        runCurrent()
    }

    private suspend fun DefaultLiveAreaRepository.joined() =
        lines().first().filterIsInstance<ChatNote.Joined>().map { it.peer.nickname }

    @Test
    fun afterAShortStopOfOurOwnOnlySomebodyNewJoins() = live(LiveHistory.OneDay) { repository ->
        comes(alex, 1)
        stopOf(alex)
        now += LiveRetention.CLEAR_AFTER_OUT_MS
        comes(alex, 1)
        assertEquals(listOf("Alex"), repository.joined(), "from before the stop")
        comes(nino, 2)
        assertEquals(listOf("Alex", "Nino"), repository.joined())

        // Each stop counts for itself, and a real leave ends it.
        stopOf(alex, nino)
        now += 1_000
        comes(nino, 1)
        area(0)
        now += 1_000
        comes(nino, 1)
        comes(alex, 2)
        assertEquals(listOf("Alex", "Nino", "Nino"), repository.joined())
        assertEquals(1, repository.lines().first().count { it is ChatNote.YouLeft })
    }

    @Test
    fun afterALongStopOfOurOwnEverybodyJoins() = live(LiveHistory.OneDay) { repository ->
        comes(alex, 1)
        stopOf(alex)
        now += LiveRetention.CLEAR_AFTER_OUT_MS + 1
        comes(alex, 1)
        assertEquals(listOf("Alex", "Alex"), repository.joined())
    }
}
