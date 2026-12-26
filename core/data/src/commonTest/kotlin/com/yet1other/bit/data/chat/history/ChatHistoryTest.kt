package com.yet1other.bit.data.chat.history

import com.yet1other.bit.domain.file.FileLimits
import com.yet1other.bit.data.space
import com.yet1other.bit.domain.chat.PhotoState
import com.yet1other.bit.domain.chat.PhotoAlbum
import com.yet1other.bit.domain.chat.MessagePhoto
import com.yet1other.bit.database.message.PeerPart
import com.yet1other.bit.database.message.NewMedia
import com.yet1other.bit.database.message.NewPhoto
import com.yet1other.bit.database.message.AlbumPlace
import com.yet1other.bit.domain.photo.Photo
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.toHex
import com.yet1other.bit.data.FailingDriver
import com.yet1other.bit.data.chat.toDomain
import com.yet1other.bit.data.live.NoLiveChat
import com.yet1other.bit.data.live.NoMessaging
import com.yet1other.bit.data.saved.SavedChat
import com.yet1other.bit.data.settings.FakeSettingsRepository
import com.yet1other.bit.database.file.FileDao
import com.yet1other.bit.database.file.FileEventSource
import com.yet1other.bit.database.file.StoredAt
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DatabaseGate
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.message.MessagePlace
import com.yet1other.bit.database.message.MessageStatus
import com.yet1other.bit.database.message.NewIncoming
import com.yet1other.bit.database.message.NewOutgoing
import com.yet1other.bit.database.message.OwnEdit
import com.yet1other.bit.database.message.PeerEdit
import com.yet1other.bit.domain.audio.EncodedVoice
import com.yet1other.bit.domain.chat.ChatEntry
import com.yet1other.bit.domain.chat.ChatHistory
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.DeleteMessagesResult as DomainDeleted
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.chat.GoTo
import com.yet1other.bit.domain.chat.HistoryPlace
import com.yet1other.bit.domain.chat.HistoryWindow
import com.yet1other.bit.domain.chat.FileState
import com.yet1other.bit.domain.chat.MessageFile
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.messaging.DeleteMessagesResult
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The window of a chat over a real database, on the JVM and on iOS. A window of 7 around a place, 2 more per load, at most 9. */
class ChatHistoryTest {

    private object NoSaved : SavedChat {
        override suspend fun isSaved(chat: ChatId) = false
        override fun header(chat: ChatId) = error("not asked")
        override fun messages() = error("not asked")
        override suspend fun note(text: String, replyTo: MessageKey?) = error("not asked")
        override suspend fun voice(voice: EncodedVoice, replyTo: MessageKey?) = error("not asked")
        override suspend fun voiceContent(key: MessageKey) = error("not asked")
        override suspend fun photos(photos: List<Photo>, caption: String, replyTo: MessageKey?) = error("not asked")
        override suspend fun photoContent(key: MessageKey) = error("not asked")
        override suspend fun file(path: String, name: String, caption: String, replyTo: MessageKey?): SendResult = error("not asked")
        override suspend fun openableFile(key: MessageKey): String? = error("not asked")
        override suspend fun edit(key: MessageKey, text: String) = error("not asked")
        override suspend fun setReactions(key: MessageKey, emoji: List<String>) = error("not asked")
        override suspend fun delete(keys: List<MessageKey>) = error("not asked")
    }

    /** Reads and deletes reach the rows; what goes to the peer is noted. */
    private class Told(private val daos: DatabaseDaos) : Messaging by NoMessaging() {
        override val movingFiles = MutableStateFlow(emptySet<MessageId>())
        val marks = mutableListOf<MessageId>()
        override suspend fun markReadUpTo(chatId: Long, upTo: MessageId) {
            marks += upTo
        }
        override suspend fun deleteMessages(ids: List<MessageId>, forEveryone: Boolean): DeleteMessagesResult {
            check(!forEveryone)
            daos.messages.deleteOnThisPhone(ids.map { it.toBytes() }, nowMs = 1)
            return DeleteMessagesResult.Committed(ids.size)
        }
    }

    private class Fixture(val test: TestScope, val gate: DatabaseGate, val disk: FailingDriver, val daos: DatabaseDaos, val dispatchers: AppDispatchers) {
        val told = Told(daos)
        val peer = ByteArray(8) { 7 }
        val settings = FakeSettingsRepository()
        var free = Long.MAX_VALUE
        val space = space(dispatchers.io) { free }
        val repository = DefaultChatHistoryRepository(daos.history, daos.messages, told, settings, NoSaved, NoLiveChat, space, dispatchers)
        var chat = ChatId(0)
        val rows get() = PrivateRows(chat, daos.history, settings, space, told.movingFiles)

        fun id(n: Int) = ByteArray(16).also { it[14] = (n shr 8).toByte(); it[15] = n.toByte() }

        fun key(n: Int) = MessageKey(id(n).toHex())

        /** Message [n] of the peer, shown at [at]. */
        suspend fun theirs(n: Int, at: Int = n, body: String = "$n") =
            daos.messages.insertIncoming(NewIncoming(id(n), chat.value, peer, n.toLong(), at.toLong(), at.toLong(), body, 0)) { at.toLong() }

        suspend fun mine(n: Int, body: String = "$n") =
            daos.messages.insertOutgoing(NewOutgoing(id(n), chat.value, peer, body, n.toLong(), 9_999, MessageStatus.SENDING))

        suspend fun delete(vararg n: Int) = daos.messages.deleteOnThisPhone(n.map(::id), nowMs = 1)

        fun history(start: HistoryPlace = HistoryPlace.Newest, open: suspend () -> HistoryRows = { rows }): ChatHistory =
            WindowedChatHistory(start, dispatchers, HistorySizes(side = 3, more = 2, most = 9), open)

        fun open(history: ChatHistory) = Screen(this, history)
    }

    private class Screen(private val fixture: Fixture, val history: ChatHistory) {
        val windows = mutableListOf<HistoryWindow>()
        private val job: Job = fixture.test.backgroundScope.launch { history.window.collect { windows += it } }

        val now: HistoryWindow get() {
            fixture.test.runCurrent()
            return windows.last()
        }
        val shown get() = now.entries.map { (it as ChatMessage).text }

        fun close() {
            job.cancel()
            fixture.test.runCurrent()
        }
    }

    private fun numbers(range: IntRange) = range.map { "$it" }

    private fun chat(messages: IntRange = IntRange.EMPTY, block: suspend Fixture.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = AppDispatchers(default = dispatcher, io = dispatcher, unconfined = dispatcher)
        val gate = DatabaseGate()
        val disk = FailingDriver((gate.wrap(inMemoryDatabaseDriverFactory()).create(null) as DriverResult.Ok).driver)
        with(Fixture(this, gate, disk, DatabaseDaos.create(AppDatabase(disk), dispatchers), dispatchers)) {
            chat = ChatId(daos.chats.ensurePrivateChat(peer, 1))
            messages.forEach { theirs(it) }
            block()
        }
    }

    @Test
    fun opensAtTheEndAndGrowsWithNewMessagesUpToTheLimit() = chat(1..20) {
        val screen = open(history())
        assertEquals(numbers(18..20), screen.shown)
        assertTrue(screen.now.hasOlder)
        assertFalse(screen.now.hasNewer)
        assertNull(screen.now.at)

        (21..30).forEach { theirs(it); screen.now }

        assertEquals(numbers(22..30), screen.shown, "the oldest ones go")
        assertEquals(0, screen.now.move, "nothing moved")
    }

    @Test
    fun anEmptyChatIsAnEmptyWindowThatFills() = chat {
        val screen = open(history(HistoryPlace.FirstUnread))
        assertEquals(HistoryWindow(emptyList(), at = null, move = 0, hasOlder = false, hasNewer = false, unread = null, unreadNow = 0), screen.now)

        theirs(1)
        assertEquals(listOf("1"), screen.shown)
        assertNull(screen.now.unread, "it came while the chat was open")
    }

    @Test
    fun opensAtTheFirstUnreadAndTheLineStaysOnceTheyAreRead() = chat(1..20) {
        daos.messages.markReadUpTo(chat.value, id(8), tellPeer = false)

        val screen = open(history(HistoryPlace.FirstUnread))

        assertEquals(numbers(6..12), screen.shown)
        assertEquals(key(9), screen.now.at)
        assertEquals(HistoryWindow.Unread(key(9), 12), screen.now.unread)
        assertEquals(12, screen.now.unreadNow)

        settings.readReceipts.value = false
        repository.markRead(chat, key(12))
        assertEquals(8, screen.now.unreadNow)
        repository.markRead(chat, key(20))
        assertEquals(0, screen.now.unreadNow)
        assertTrue(screen.now.hasNewer, "there is more, all of it read")
        assertEquals(HistoryWindow.Unread(key(9), 12), screen.now.unread)
    }

    /** Only the count tells of them: nothing in the window or after it changed. */
    @Test
    fun aLateMessageAboveTheWindowAndReadingItAreEmitted() = chat(1..20) {
        daos.messages.markReadUpTo(chat.value, id(20), tellPeer = false)
        mine(30)
        val screen = open(history())
        assertEquals(0, screen.now.unreadNow)

        theirs(31, at = 2)
        assertEquals(listOf(0, 1), screen.now.let { screen.windows.map(HistoryWindow::unreadNow) })
        daos.messages.markReadUpTo(chat.value, id(31), tellPeer = false)
        assertEquals(listOf(0, 1, 0), screen.now.let { screen.windows.map(HistoryWindow::unreadNow) })
    }

    @Test
    fun withNothingUnreadItOpensAtTheEnd() = chat(1..20) {
        daos.messages.markReadUpTo(chat.value, id(20), tellPeer = false)

        val screen = open(history(HistoryPlace.FirstUnread))

        assertEquals(numbers(18..20), screen.shown)
        assertNull(screen.now.at)
        assertNull(screen.now.unread)
    }

    @Test
    fun loadsOlderAndNewerAndDropsTheOtherEnd() = chat(1..30) {
        val screen = open(history(HistoryPlace.Message(key(15))))
        assertEquals(numbers(12..18), screen.shown)

        screen.history.loadOlder()
        assertEquals(numbers(10..18), screen.shown)
        screen.history.loadOlder()
        assertEquals(numbers(8..16), screen.shown, "at most 9")
        repeat(8) { screen.history.loadOlder(); screen.now }
        assertEquals(numbers(1..9), screen.shown)
        assertFalse(screen.now.hasOlder)
        assertTrue(screen.now.hasNewer)

        repeat(20) { screen.history.loadNewer(); screen.now }
        assertEquals(numbers(22..30), screen.shown)
        assertFalse(screen.now.hasNewer)
        assertTrue(screen.now.hasOlder)
        assertEquals(0, screen.now.move, "loading moves nothing")
    }

    /** The user reads the first messages of a short chat while the peer writes. */
    @Test
    fun afterLoadOlderNewMessagesDoNotTakeTheFirstOnesAway() = chat(1..8) {
        val screen = open(history())
        repeat(3) { screen.history.loadOlder(); screen.now }
        assertEquals(numbers(1..8), screen.shown)

        (9..12).forEach { theirs(it); screen.now }

        assertEquals(numbers(1..9), screen.shown)
        assertTrue(screen.now.hasNewer)

        repeat(2) { screen.history.loadNewer(); screen.now }
        assertEquals(numbers(4..12), screen.shown)
        assertFalse(screen.now.hasNewer)
    }

    @Test
    fun goesToAPlaceOrSaysThatItIsGone() = chat(1..30) {
        val screen = open(history())
        screen.now

        assertEquals(GoTo.Shown, screen.history.goTo(HistoryPlace.Message(key(10))))
        assertEquals(numbers(7..13), screen.shown)
        assertEquals(key(10) to 1, screen.now.at to screen.now.move)

        delete(20)
        assertEquals(GoTo.Gone, screen.history.goTo(HistoryPlace.Message(key(20))))
        assertEquals(numbers(7..13), screen.shown)
        assertEquals(1, screen.now.move)

        assertEquals(GoTo.Shown, screen.history.goTo(HistoryPlace.Message(key(10))))
        assertEquals(2, screen.now.move, "the same place again: the list goes there again")

        assertEquals(GoTo.Shown, screen.history.goTo(HistoryPlace.Time(Instant.fromEpochMilliseconds(20))))
        assertEquals(key(21), screen.now.at, "20 is gone, so the next one")

        assertEquals(GoTo.Shown, screen.history.goTo(HistoryPlace.Time(Instant.fromEpochMilliseconds(99))))
        assertEquals(numbers(28..30), screen.shown)
        assertNull(screen.now.at)
    }

    @Test
    fun ofTwoMovesAtOnceTheLaterOneWins() = chat(1..30) {
        val screen = open(history())
        screen.now

        val first = test.async { screen.history.goTo(HistoryPlace.Message(key(5))) }
        val second = test.async { screen.history.goTo(HistoryPlace.Message(key(20))) }

        assertEquals(GoTo.Overtaken, first.await())
        assertEquals(GoTo.Shown, second.await())
        assertEquals(key(20), screen.now.at)
        assertTrue(screen.windows.none { it.at == key(5) })
    }

    /** The first move is being read when the second one comes: its window must not flash up. */
    @Test
    fun aMoveThatIsBeingReadGivesWayToALaterOne() = chat(1..30) {
        val gate = CompletableDeferred<Unit>()
        val slow = object : HistoryRows by rows {
            override suspend fun placeOf(key: MessageKey): MessagePlace? {
                if (key == key(5)) gate.await()
                return rows.placeOf(key)
            }
        }
        val screen = open(history { slow })
        screen.now
        val first = test.async { screen.history.goTo(HistoryPlace.Message(key(5))) }
        test.runCurrent()
        val second = test.async { screen.history.goTo(HistoryPlace.Message(key(20))) }
        test.runCurrent()
        gate.complete(Unit)

        assertEquals(GoTo.Overtaken, first.await())
        assertEquals(GoTo.Shown, second.await())
        assertEquals(key(20) to 1, screen.now.at to screen.now.move)
        assertTrue(screen.windows.none { it.at == key(5) })
    }

    @Test
    fun beforeTheWindowIsCollectedAMoveSetsTheStart() = chat(1..30) {
        val history = history()

        assertEquals(GoTo.Gone, history.goTo(HistoryPlace.Message(key(77))))
        assertEquals(GoTo.Shown, history.goTo(HistoryPlace.Message(key(10))))

        val screen = open(history)
        assertEquals(numbers(7..13), screen.shown)
        assertEquals(1, screen.windows.size, "opened there, not moved there")
    }

    /** The screen went and came back over the same history. */
    @Test
    fun aSecondCollectionOpensAnewAtTheNewStart() = chat(1..30) {
        val first = open(history(HistoryPlace.FirstUnread))
        assertEquals(key(1), first.now.unread?.first)
        first.close()
        daos.messages.markReadUpTo(chat.value, id(30), tellPeer = false)

        assertEquals(GoTo.Shown, first.history.goTo(HistoryPlace.Message(key(20))))
        val second = open(first.history)

        assertEquals(numbers(17..23), second.shown)
        assertEquals(key(20), second.now.at)
        assertNull(second.now.unread)
    }

    @Test
    fun aMoveWhenTheScreenClosesIsOvertaken() = chat(1..30) {
        val reading = MutableStateFlow(false)
        val held = object : HistoryRows by rows {
            override suspend fun placeOf(key: MessageKey): MessagePlace? {
                reading.value = true
                awaitCancellation()
            }
        }
        val screen = open(history { held })
        screen.now
        val move = test.async { screen.history.goTo(HistoryPlace.Message(key(5))) }
        test.runCurrent()
        assertTrue(reading.value)

        screen.close()

        assertEquals(GoTo.Overtaken, move.await())
    }

    @Test
    fun aLateMessageStandsInItsPlaceAndMovesNothing() = chat(1..20) {
        val screen = open(history(HistoryPlace.Message(key(10))))
        screen.now

        theirs(101, at = 9, body = "late, here")
        theirs(102, at = 2, body = "late, above")
        theirs(103, at = 19, body = "late, below")

        assertEquals(listOf("7", "8", "9", "late, here", "10", "11", "12", "13"), screen.shown)
        assertEquals(0, screen.now.move)
    }

    @Test
    fun aDeletedAnchorFirstUnreadOrWholeWindowLeavesAWindow() = chat(1..30) {
        daos.messages.markReadUpTo(chat.value, id(9), tellPeer = false)
        val screen = open(history(HistoryPlace.FirstUnread))
        assertEquals(numbers(7..13), screen.shown)

        delete(10)
        assertEquals(listOf("7", "8", "9", "11", "12", "13"), screen.shown)

        delete(7, 13)
        assertEquals(listOf("8", "9", "11", "12"), screen.shown, "the places at the edges hold without their messages")
        screen.history.loadOlder()
        assertEquals(listOf("5", "6", "8", "9", "11", "12"), screen.shown)

        delete(5, 6, 8, 9, 11, 12)
        assertEquals(listOf("3", "4", "14", "15"), screen.shown, "what stands around is read instead")

        delete(*(1..30).toList().toIntArray())
        assertEquals(emptyList(), screen.shown)
        assertFalse(screen.now.hasOlder || screen.now.hasNewer)
        theirs(31)
        assertEquals(listOf("31"), screen.shown)
    }

    @Test
    fun aChangeInTheWindowShowsAndOneOutsideEmitsNothing() = chat(1..20) {
        mine(21, "mine")
        mine(22, "mine too")
        daos.messages.markReadUpTo(chat.value, id(20), tellPeer = false)
        val screen = open(history())
        assertEquals(DeliveryStatus.Sending, (screen.now.entries.last() as ChatMessage).status)

        daos.messages.markDelivered(id(22), 50)
        assertEquals(DeliveryStatus.Delivered, (screen.now.entries.last() as ChatMessage).status)

        val before = screen.windows.size
        val other = daos.chats.ensurePrivateChat(ByteArray(8) { 9 }, 1)
        daos.messages.insertIncoming(NewIncoming(id(500), other, ByteArray(8) { 9 }, 1, 1, 1, "elsewhere", 0)) { 1 }
        delete(3)
        screen.now
        assertEquals(before, screen.windows.size)
    }

    /** The model is the list of all messages in order: a window is always a part of it without holes, and says what is around it. */
    @Test
    fun aWindowIsAlwaysAPartOfTheChatWithoutHoles() = chat(1..12) {
        val random = Random(7)
        val all = (1..12).associateWith { it }.toMutableMap() // number to time; many share one time
        val screen = open(history(HistoryPlace.Message(key(6))))
        var next = 200
        repeat(300) { step ->
            when (random.nextInt(8)) {
                0, 1, 2 -> (next++).let { n -> random.nextInt(1, 9).let { at -> theirs(n, at); all[n] = at } }
                3, 4 -> all.keys.randomOrNull(random)?.let { delete(it); all -= it }
                5 -> screen.history.loadOlder()
                6 -> screen.history.loadNewer()
                else -> all.keys.randomOrNull(random)?.let { n ->
                    val move = test.async { screen.history.goTo(HistoryPlace.Message(key(n))) }
                    assertEquals(GoTo.Shown, move.await())
                    assertTrue(key(n) in screen.now.entries.map(ChatEntry::key))
                }
            }
            val order = all.entries.sortedWith(compareBy({ it.value }, { it.key })).map { key(it.key) }
            val window = screen.now
            val shown = window.entries.map(ChatEntry::key)
            assertTrue(shown.size <= 9 && (shown.size >= 2 || shown.size == order.size), "step $step: ${shown.size} of ${order.size}")
            if (shown.isEmpty()) return@repeat
            val from = order.indexOf(shown.first())
            assertEquals(order.subList(from, from + shown.size), shown, "step $step")
            assertEquals(from > 0, window.hasOlder, "step $step")
            assertEquals(from + shown.size < order.size, window.hasNewer, "step $step")
            assertEquals(order.size, window.unreadNow, "step $step")
        }
    }

    /** Saved messages and the Live area cut their window from a list. */
    @Test
    fun aListGivesTheSameWindows() = chat {
        val list = MutableStateFlow((1..20).map { ChatMessage(key(it), "$it", mine = true, status = null, at = Instant.fromEpochMilliseconds(it / 2L)) })
        val screen = open(history(HistoryPlace.FirstUnread) { ListRows(list) })
        assertEquals(numbers(18..20), screen.shown, "nothing in them is unread")
        assertEquals(0, screen.now.unreadNow)

        assertEquals(GoTo.Shown, screen.history.goTo(HistoryPlace.Message(key(9))))
        assertEquals(numbers(6..12), screen.shown)
        screen.history.loadNewer()
        assertEquals(numbers(6..14), screen.shown)
        list.value = list.value.filter { it.text != "10" }
        assertEquals(numbers(6..9) + numbers(11..14), screen.shown)
        assertEquals(GoTo.Gone, screen.history.goTo(HistoryPlace.Message(key(10))))
    }

    @Test
    fun searchFindsAnyAlphabetInEveryPartOfTheChat() = chat {
        (1..1_201).forEach { theirs(it, body = if (it % 400 == 1) "ПРИВЕТ $it" else "$it") }

        val seen = mutableListOf<List<MessageKey>>()
        val job = test.backgroundScope.launch { repository.search(chat, " привет ").collect { seen += it } }
        test.runCurrent()
        assertEquals(listOf(listOf(1, 401, 801, 1201).map(::key)), seen)

        theirs(1_300, body = "привет")
        test.runCurrent()
        delete(401)
        test.runCurrent()
        assertEquals(listOf(1, 801, 1201, 1300).map(::key), seen.last())
        job.cancel()

        val none = mutableListOf<List<MessageKey>>()
        test.backgroundScope.launch { repository.search(chat, "  ").collect { none += it } }
        test.runCurrent()
        assertEquals(listOf(emptyList()), none)
    }

    /** Photo [n] of the peer, two parts of which none is here. */
    private suspend fun Fixture.theirPhoto(n: Int, caption: String, album: AlbumPlace? = null) = daos.messages.insertIncomingMedia(
        NewIncoming(id(n), chat.value, peer, n.toLong(), n.toLong(), n.toLong(), caption, 0),
        NewMedia("image/jpeg", size = 3, parts = 2, sha256 = ByteArray(32), photo = NewPhoto(640, 480, "LEHV6n", album)),
    ) { n.toLong() }

    @Test
    fun aPhotoIsInTheWindowWithItsPartsAndCoveredUntilIWroteToThePeer() = chat {
        theirPhoto(1, "the sea", AlbumPlace(-7, 0, 2))
        theirPhoto(2, "")
        val screen = open(history())
        fun photos() = screen.now.entries.mapNotNull { (it as ChatMessage).photo }

        val first = MessagePhoto(640, 480, "LEHV6n", PhotoState.Receiving, partsHere = 0, parts = 2, album = PhotoAlbum("-7", 0, 2), covered = true)
        assertEquals(listOf(first, first.copy(album = null)), photos())
        assertEquals(listOf("the sea", ""), screen.shown)
        assertTrue(screen.now.entries.none { (it as ChatMessage).needsUpdate })

        suspend fun part(index: Int, vararg data: Byte) =
            daos.messages.applyPeerPart(PeerPart(id(0x100 + index), id(1), peer, index, data, 5), { ByteArray(32) }, { _, _, _ -> true }, staleUpToMs = 0)
        part(0, 1)
        assertEquals(PhotoState.Receiving to 1, photos().first().let { it.state to it.partsHere })
        part(1, 2, 3)
        assertEquals(PhotoState.Complete to 2, photos().first().let { it.state to it.partsHere })

        daos.messages.insertOutgoing(NewOutgoing(id(3), chat.value, peer, "nice", 3, 9_999, MessageStatus.SENDING, replyTo = id(1)))
        assertEquals(listOf(false, false), photos().map { it.covered }, "I wrote to this peer")
        val quote = (screen.now.entries.last() as ChatMessage).replyTo
        assertEquals("the sea" to true, quote?.let { it.text to it.photo })
    }

    @Test
    fun aPhotoWithoutRoomSaysSoUntilThereIsRoomAgain() = chat {
        theirPhoto(1, "")
        daos.messages.applyPeerPart(PeerPart(id(0x100), id(1), peer, 0, byteArrayOf(1), 5), { ByteArray(32) }, { _, _, _ -> true }, staleUpToMs = 0)
        val screen = open(history())
        val message = mutableListOf<PhotoState?>()
        test.backgroundScope.launch { repository.message(chat, key(1)).collect { message += it?.photo?.state } }
        fun state() = (screen.now.entries.single() as ChatMessage).photo?.state
        assertEquals(PhotoState.Receiving, state())

        free = 0
        test.advanceTimeBy(10_001)
        assertEquals(PhotoState.NoSpace, state())
        free = Long.MAX_VALUE
        test.advanceTimeBy(10_001)
        assertEquals(PhotoState.Receiving, state())
        assertEquals<List<PhotoState?>>(listOf(PhotoState.Receiving, PhotoState.NoSpace, PhotoState.Receiving), message)

        daos.messages.applyPeerPart(PeerPart(id(0x101), id(1), peer, 1, byteArrayOf(2, 3), 5), { ByteArray(32) }, { _, _, _ -> true }, staleUpToMs = 0)
        free = 0
        test.advanceTimeBy(10_001)
        assertEquals(PhotoState.Complete, state(), "a whole one needs no room")
    }

    /** Row by row: the button is there exactly when [FileDao.accept] takes the file, except for a first ask. */
    @Test
    fun aFileCanBeAskedForAgainExactlyWhenTheDatabaseTakesIt() = chat {
        val files = AppDatabase(disk).fileQueries
        theirs(1)
        mine(2, "a text")
        for (n in 1..2) files.insertFile(id(n), "a.pdf", 10, ByteArray(32), ByteArray(32), 4, offer = 1, offer_event = id(8 + n), expires_at = 9, stored_name = null, stored_key = null)
        val screen = open(history())
        fun file(n: Int) = checkNotNull((screen.now.entries[n - 1] as ChatMessage).file)
        val events = FileEventSource(nowMs = 20, expiresAtMs = 30, newId = { id(0x77) }) { _, _, _, _ -> ByteArray(1) }

        for (state in listOf("OFFERED", "WANTED", "CANCELLED", "EXPIRED", "BROKEN", "COMPLETE")) for (withdrawn in 0L..1L) for (n in 1..2) {
            val name = "$state, withdrawn $withdrawn, ${if (n == 1) "the peer's" else "own"}"
            files.setFileState(state, withdrawn, next_chunk = 0, stored_name = "f$n", stored_key = ByteArray(32), message_id = id(n))
            val shown = file(n).canAskAgain
            assertEquals(n == 1 && withdrawn == 0L && state in setOf("CANCELLED", "BROKEN"), shown, name)
            val taken = daos.files.accept(chat.value, id(n), StoredAt("s", ByteArray(32)), room = false, events) != null
            assertEquals(taken && state != "OFFERED", shown, name)
        }
    }

    @Test
    fun aFileIsInTheWindowWithItsStateAndQuotedByItsName() = chat {
        val files = AppDatabase(disk).fileQueries
        theirs(1, body = "read this")
        files.insertFile(id(1), "a.pdf", 10, ByteArray(32), ByteArray(32), 4, offer = 1, offer_event = id(9), expires_at = 9, stored_name = "s1", stored_key = ByteArray(32))
        mine(2, "a text")
        daos.messages.insertOutgoing(NewOutgoing(id(3), chat.value, peer, "I did", 3, 9_999, MessageStatus.SENDING, replyTo = id(1)))
        val screen = open(history())
        fun message(n: Int) = screen.now.entries[n] as ChatMessage

        assertEquals(MessageFile("a.pdf", 10, FileState.Offered), message(0).file)
        assertEquals("read this" to false, message(0).let { it.text to it.needsUpdate })
        assertNull(message(1).file)
        assertEquals("a.pdf" to "read this", message(2).replyTo?.let { it.file to it.text })
        assertEquals("I did", daos.chats.chatSummaries().first().single().last_body)

        for ((state, shown) in listOf(
            "WANTED" to (FileState.WaitingNearby to 8L), "CANCELLED" to (FileState.Cancelled to 8L), "EXPIRED" to (FileState.Expired to 8L),
            "BROKEN" to (FileState.Broken to 8L), "COMPLETE" to (FileState.Complete to 10L),
        )) {
            files.setFileState(state, withdrawn = 0, next_chunk = 2, stored_name = "s1", stored_key = ByteArray(32), message_id = id(1))
            assertEquals(shown, message(0).file?.let { it.state to it.bytesHere }, state)
        }
        files.setFileState("WANTED", withdrawn = 0, next_chunk = 1, stored_name = "s1", stored_key = ByteArray(32), message_id = id(1))
        assertEquals(FileState.WaitingNearby to 4L, message(0).file?.let { it.state to it.bytesHere })
        told.movingFiles.value = setOf(MessageId.of(id(1)))
        assertEquals(FileState.Transferring, message(0).file?.state)
        told.movingFiles.value = emptySet()
        free = FileLimits.MIN_FREE_BYTES + 5 // 6 bytes are missing, and the check is of a low disk too
        settings.readReceipts.value = false
        assertEquals(FileState.NoSpace, message(0).file?.state)
        free += 1
        settings.readReceipts.value = true
        assertEquals(FileState.WaitingNearby, message(0).file?.state)

        delete(2, 3)
        assertEquals("a.pdf", daos.chats.chatSummaries().first().single().last_file)
    }

    /** A notification marks read up to this key, so it must be of the very message whose text it shows. */
    @Test
    fun theChatRowHasTheKeyOfTheMessageItShows() = chat {
        suspend fun last() = daos.chats.chatSummaries().first().single().toDomain(emptySet()).lastMessage?.let { it.key to it.text }
        theirs(1, at = 10, body = "newest by time")
        assertEquals(key(1) to "newest by time", last())
        theirs(2, at = 5, body = "came last")
        assertEquals(key(1) to "newest by time", last())
        theirs(3, at = 10, body = "same time, sent later")
        assertEquals(key(3) to "same time, sent later", last())
        assertEquals(key(3), open(history()).now.entries.last().key, "the last one in the chat too")

        delete(1, 3)
        assertEquals(key(2) to "came last", last())
        delete(2)
        assertNull(last())
    }

    @Test
    fun searchFindsACaptionAndItsEdit() = chat(1..3) {
        theirPhoto(4, "the sea")
        val seen = mutableListOf<List<MessageKey>>()
        test.backgroundScope.launch { repository.search(chat, "SEA").collect { seen += it } }
        test.runCurrent()
        assertEquals(listOf(key(4)), seen.last())

        daos.messages.applyPeerEdit(PeerEdit(id(50), id(4), peer, version = 7, text = null, receivedAtMs = 9, caption = ""))
        test.runCurrent()
        assertEquals(emptyList(), seen.last())
    }

    /** The new message takes the rowid of the deleted one, and their number stays. */
    @Test
    fun searchSeesAnEditedText() = chat(1..5) {
        mine(6, "the bakery")
        val seen = mutableListOf<List<MessageKey>>()
        test.backgroundScope.launch { repository.search(chat, "bakery").collect { seen += it } }
        test.runCurrent()
        suspend fun theirs(event: Int, version: Long, text: String) =
            assertTrue(daos.messages.applyPeerEdit(PeerEdit(id(event), id(3), peer, version, text, receivedAtMs = 9)))
        suspend fun mine(event: Int, version: Long, text: String) =
            daos.messages.editOwn(OwnEdit(chat.value, id(6), text, id(event), 9, 9_999), { true }, { version }) { _, _ -> ByteArray(1) }

        theirs(50, version = 7, "at the bakery")
        test.runCurrent()
        mine(51, version = 7, "the cinema") // never went out: no trace of an edit but the text
        test.runCurrent()
        theirs(52, version = Long.MAX_VALUE, "at the cinema")
        test.runCurrent()

        assertEquals(listOf(listOf(key(6)), listOf(key(3), key(6)).sortedBy { it.value }, listOf(key(3)), emptyList()), seen)
    }

    @Test
    fun anEditedTextChangesInItsPlaceAndInItsQuotes() = chat(1..5) {
        daos.messages.insertOutgoing(NewOutgoing(id(6), chat.value, peer, "6", 6, 9_999, MessageStatus.SENDING, replyTo = id(4)))
        val screen = open(history())
        assertEquals(listOf("4", "5", "6"), screen.shown)
        val unread = screen.now.unreadNow

        daos.messages.applyPeerEdit(PeerEdit(id(50), id(4), peer, version = 7, "four", receivedAtMs = 9))

        assertEquals(listOf("four", "5", "6"), screen.shown)
        val shown = screen.now.entries.map { it as ChatMessage }
        assertEquals(listOf(true, false, false), shown.map { it.edited })
        assertEquals("four", shown.last().replyTo?.text)
        assertEquals(unread, screen.now.unreadNow)
    }

    @Test
    fun searchSeesAMessageThatCameRightAfterTheNewestWasDeleted() = chat(1..5) {
        val seen = mutableListOf<List<MessageKey>>()
        test.backgroundScope.launch { repository.search(chat, "x").collect { seen += it } }
        test.runCurrent()

        delete(5)
        theirs(6, body = "x")
        test.runCurrent()

        assertEquals(listOf(emptyList(), listOf(key(6))), seen)
    }

    @Test
    fun oneMessageAndASelectionAreReadWhereverTheyAre() = chat(1..30) {
        val seen = mutableListOf<ChatMessage?>()
        test.backgroundScope.launch { repository.message(chat, key(4)).collect { seen += it } }
        test.runCurrent()
        theirs(40)
        delete(4)
        test.runCurrent()

        assertEquals(listOf("4", null), seen.map { it?.text })
        assertEquals(listOf("2", "29"), repository.messages(chat, setOf(key(29), key(4), key(2), MessageKey("not a key"))).map { it.text })
    }

    @Test
    fun aReadTheDatabaseRefusedIsDoneAgainWithWhatWasAsked() = chat(1..30) {
        val screen = open(history())
        screen.now
        disk.fails = { true }
        val move = test.async { screen.history.goTo(HistoryPlace.Message(key(10))) }
        screen.history.loadOlder()
        assertEquals(numbers(28..30), screen.shown, "the screen keeps what it shows")
        assertTrue(move.isActive)

        disk.works()
        test.advanceTimeBy(5_000)

        assertEquals(GoTo.Shown, move.await())
        assertEquals(numbers(5..13), screen.shown)
        assertEquals(1, screen.now.move)
    }

    @Test
    fun aWipeUnderAnOpenWindowEndsItQuietly() = chat(1..30) {
        val screen = open(history())
        screen.now

        gate.seal()
        val move = test.async { runCatching { screen.history.goTo(HistoryPlace.Message(key(10))) }.getOrNull() }
        screen.history.loadOlder()

        assertEquals(numbers(28..30), screen.shown)
        assertTrue(move.await() != GoTo.Shown, "it ends, and shows nothing")
    }

    @Test
    fun readingTellsThePeerOnlyWithReceiptsOn() = chat(1..5) {
        settings.readReceipts.value = false
        repository.markRead(chat, key(2))
        assertEquals(emptyList(), told.marks)
        assertEquals(3, daos.chats.chatSummaries().first().single().unread)

        settings.readReceipts.value = true
        repository.markRead(chat, key(4))
        repository.markRead(chat, MessageKey("not a key"))
        assertEquals(listOf(key(4).value), told.marks.map { it.toBytes().toHex() })
    }

    @Test
    fun aReadMessageShowsDeliveredWhileReceiptsAreOff() = chat {
        mine(1)
        daos.messages.markDelivered(id(1), 50)
        daos.messages.applyPeerRead(peer, id(1), 60)
        val screen = open(history())
        fun status() = (screen.now.entries.single() as ChatMessage).status
        assertEquals(DeliveryStatus.Read, status())

        settings.readReceipts.value = false
        assertEquals(DeliveryStatus.Delivered, status())
    }

    @Test
    fun clearTakesEveryMessageOfTheChatAlsoOutOfTheWindow() = chat(1..30) {
        mine(40)
        val screen = open(history())
        screen.now

        assertEquals(DomainDeleted.Committed(31), repository.clear(chat))
        assertEquals(emptyList(), screen.shown)
        assertEquals(DomainDeleted.Committed(0), repository.clear(chat))
    }
}
