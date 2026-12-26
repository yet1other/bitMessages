package com.yet1other.bit.data.storage

import com.yet1other.bit.data.NoFiles
import com.yet1other.bit.data.space
import com.yet1other.bit.data.chat.history.DefaultChatHistoryRepository
import com.yet1other.bit.data.chat.history.messagesOf
import com.yet1other.bit.domain.chat.HistoryPlace
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.toBytes
import com.yet1other.bit.common.state.RandomBytes
import com.yet1other.bit.common.state.SystemClocks
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.data.identity.FakeAppPresence
import com.yet1other.bit.data.FailingDriver
import com.yet1other.bit.data.chat.DefaultChatDraftRepository
import com.yet1other.bit.data.chat.DefaultChatRepository
import com.yet1other.bit.data.identity.DefaultIdentityRepository
import com.yet1other.bit.data.live.DefaultLiveAreaRepository
import com.yet1other.bit.data.live.LiveEvent
import com.yet1other.bit.data.live.LiveOutgoing
import com.yet1other.bit.data.live.LiveRecording
import com.yet1other.bit.data.live.LiveRetention
import com.yet1other.bit.data.live.LiveSource
import com.yet1other.bit.data.outbox.DefaultOutboxRepository
import com.yet1other.bit.data.peer.DefaultBlockRepository
import com.yet1other.bit.data.peer.DefaultPeerRepository
import com.yet1other.bit.data.peer.DefaultPeopleRepository
import com.yet1other.bit.data.peer.PeerRetention
import com.yet1other.bit.data.saved.DefaultSavedMessagesRepository
import com.yet1other.bit.data.settings.DefaultAppearanceRepository
import com.yet1other.bit.data.settings.DefaultNotificationSettingsRepository
import com.yet1other.bit.data.settings.DefaultSettingsRepository
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DatabaseGate
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.message.NewIncoming
import com.yet1other.bit.domain.audio.EncodedVoice
import com.yet1other.bit.domain.chat.ChatDraft
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatPlace
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.domain.settings.AppVersion
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.domain.settings.ColorPalette
import com.yet1other.bit.domain.settings.MessageTextSize
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.messaging.DeleteMessagesResult
import com.yet1other.bit.messaging.EditTextResult
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.messaging.OutboxControl
import com.yet1other.bit.messaging.PeerBlocks
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.messaging.SendFileResult
import com.yet1other.bit.messaging.SendTextResult
import com.yet1other.bit.messaging.SendVoiceResult
import com.yet1other.bit.messaging.SetReactionsResult
import com.yet1other.bit.messaging.VoiceNote
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.vault.DefaultKeyVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Every repository over a real database that refuses for a while: what the features see of it (`NotStoredException`). */
@OptIn(ExperimentalCoroutinesApi::class)
class NotStoredTest {
    private val gate = DatabaseGate()
    private val disk = FailingDriver((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
    private val driver = (gate.wrap { DriverResult.Ok(disk) }.create(null) as DriverResult.Ok).driver
    private val alex = PeerId(7)
    private val wall = WallClock { 1_000_000 }
    private var next = 0
    private val random = RandomBytes { size -> ByteArray(size) { 0 }.also { it[0] = (++next).toByte() } }
    private val voice = EncodedVoice(byteArrayOf(2, 1, 1), 20, listOf(1))

    /** Each function writes, as the real one does. */
    private class WritingMessaging(private val daos: DatabaseDaos) : Messaging, OutboxControl {
        private suspend fun write() = daos.settings.put("test", "1")
        override val nearby = MutableStateFlow(emptySet<com.yet1other.bit.transport.PeerId>())
        override val typing = MutableStateFlow(emptySet<com.yet1other.bit.transport.PeerId>())
        override suspend fun sendText(chatId: Long, text: String, replyTo: MessageId?): SendTextResult = SendTextResult.Invalid.also { write() }
        override suspend fun sendVoice(chatId: Long, note: VoiceNote, replyTo: MessageId?): SendVoiceResult = SendVoiceResult.Invalid.also { write() }
        override suspend fun sendFile(chatId: Long, path: String, name: String, caption: String, replyTo: MessageId?): SendFileResult = SendFileResult.Invalid.also { write() }
        override suspend fun acceptFile(chatId: Long, id: MessageId) = write()
        override suspend fun cancelFile(chatId: Long, id: MessageId) = write()
        override suspend fun setReactions(target: MessageId, emoji: List<String>): SetReactionsResult = SetReactionsResult.Unchanged.also { write() }
        override suspend fun editText(chatId: Long, id: MessageId, text: String): EditTextResult = EditTextResult.Done.also { write() }
        override suspend fun deleteMessages(ids: List<MessageId>, forEveryone: Boolean): DeleteMessagesResult = DeleteMessagesResult.NotOwn.also { write() }
        override suspend fun markReadUpTo(chatId: Long, upTo: MessageId) = write()
        override suspend fun setTyping(chatId: Long, typing: Boolean) = write()
        override suspend fun chatWith(peer: com.yet1other.bit.transport.PeerId) = 0L
        override suspend fun sendAgain(chatId: Long, id: MessageId): SendAgainResult = SendAgainResult.Queued.also { write() }
    }

    private object NoBlocks : PeerBlocks {
        override suspend fun block(peer: com.yet1other.bit.transport.PeerId) = false
        override suspend fun unblock(peer: com.yet1other.bit.transport.PeerId) = false
    }

    private object Air : LiveSource {
        override val events = MutableSharedFlow<LiveEvent>()
        override suspend fun broadcast(message: LiveOutgoing) = true
    }

    private inner class App(test: TestScope) {
        private val io = StandardTestDispatcher(test.testScheduler)
        private val dispatchers = AppDispatchers(default = io, io = io, unconfined = io)
        val daos = DatabaseDaos.create(AppDatabase(driver), dispatchers)
        private val messaging = WritingMessaging(daos)
        private val vault = DefaultKeyVault(MemorySecretStore())
        val settings = DefaultSettingsRepository(daos.settings, daos.messages, AppVersion("1.0"))
        val notifications = DefaultNotificationSettingsRepository(daos.settings)
        val appearance = DefaultAppearanceRepository(daos.settings)
        val saved = DefaultSavedMessagesRepository(daos.saved, daos.settings, wall, random, NoFiles)
        val live = DefaultLiveAreaRepository(
            daos.live, Air, LiveRetention(daos.live, daos.settings), PeerRetention(daos.peers, messaging, daos.settings), wall, random, dispatchers,
        )
        val chats = DefaultChatRepository(daos.chats, daos.messages, messaging, settings, saved, live, vault, dispatchers, wall)
        val history = DefaultChatHistoryRepository(daos.history, daos.messages, messaging, settings, saved, live, space(), dispatchers)
        val drafts = DefaultChatDraftRepository(daos.drafts, dispatchers)
        val outbox = DefaultOutboxRepository(daos.messages, messaging, messaging, dispatchers)
        val peers = DefaultPeerRepository(daos.peers, daos.blocks, dispatchers)
        val people = DefaultPeopleRepository(daos.peers, messaging, dispatchers)
        val blocks = DefaultBlockRepository(daos.blocks, NoBlocks, dispatchers)
        val identity = DefaultIdentityRepository(
            vault, daos.identities,
            object : MeshRuntime {
                override val mode = MutableStateFlow(RuntimeMode.Stopped)
                override fun start() = Unit
                override suspend fun stop() = Unit
            },
            object : LiveRecording {
                override fun start() = Unit
            },
            object : BluetoothAccess {
                override val permission = MutableStateFlow(BluetoothPermission.Denied)
                override suspend fun request() = BluetoothPermission.Denied
                override fun openSettings() = Unit
            },
            settings, wall, FakeAppPresence(), SystemClocks.monotonic, dispatchers,
        )
    }

    private val message = ByteArray(16) { 2 }
    private val key = MessageKey("02".repeat(16))

    private suspend fun App.withAMessage(): ChatId {
        val peer = alex.value.toBytes()
        val chat = daos.chats.ensurePrivateChat(peer, 1)
        daos.messages.insertIncoming(NewIncoming(message, chat, peer, 1, 10, 10, "a", 0)) { 10 }
        return ChatId(chat)
    }

    /** By name, what a screen asks for and waits. */
    private suspend fun App.calls(): Map<String, suspend () -> Any?> {
        val chat = withAMessage()
        val untouched = ChatId(daos.chats.ensurePrivateChat(PeerId(8).value.toBytes(), 1)) // opening writes the first time only
        val notes = saved.chat()
        chats.sendText(notes, "a", null)
        val note = history.messagesOf(notes).single().key
        val area = live.chat()
        assertNotNull(identity.prepare()) // the keys are in the vault, not in the database
        return mapOf(
            "privateChat" to { chats.privateChat(PeerId(9)) },
            "markOpened" to { chats.markOpened(untouched) },
            "sendText" to { chats.sendText(chat, "a", null) },
            "sendVoice" to { chats.sendVoice(chat, voice, null) },
            "sendFile" to { chats.sendFile(chat, "/tmp/a", "a.pdf") },
            "acceptFile" to { chats.acceptFile(chat, key) },
            "cancelFile" to { chats.cancelFile(chat, key) },
            "setReactions" to { chats.setReactions(chat, key, listOf("👍")) },
            "editText" to { chats.editText(chat, key, "b") },
            "edit a note" to { chats.editText(notes, note, "b") },
            "deleteMessages" to { chats.deleteMessages(chat, listOf(key), forEveryone = false) },
            "markRead" to { history.markRead(chat, key) },
            "clear" to { history.clear(chat) },
            "setTyping" to { chats.setTyping(chat, true) },
            "setPinned" to { chats.setPinned(setOf(chat), true) },
            "setMuted" to { chats.setMuted(setOf(chat), true) },
            "setArchived" to { chats.setArchived(setOf(chat), true) },
            "setDraft" to { drafts.setDraft(chat, ChatDraft("a", null, Instant.fromEpochMilliseconds(1))) },
            "setPlace" to { drafts.setPlace(notes, ChatPlace(note, 0)) },
            "a note" to { chats.sendText(notes, "a", null) },
            "a voice note to yourself" to { chats.sendVoice(notes, voice, null) },
            "a Live text" to { chats.sendText(area, "a", null) },
            "the Live chat" to { live.chat() },
            "the Saved chat" to { saved.chat() },
            "save" to { saved.save(listOf(SavedItem("a", null))) },
            "restoreOnce" to { saved.restoreOnce(listOf(SavedItem("a", null))) },
            "setEraseOnWipe" to { saved.setEraseOnWipe(false) },
            "outbox.sendAgain" to { outbox.sendAgain(chat, key) },
            "finish" to { identity.finish("Kim", null) },
            "rename" to { identity.rename("Kim") },
            "setAvatar" to { identity.setAvatar(Avatar.Shape(1, 1)) },
            "setTheme" to { settings.setTheme(ThemeMode.Dark) },
            "setReadReceipts on" to { settings.setReadReceipts(true) },
            "setReadReceipts off" to { settings.setReadReceipts(false) },
            "setTypingIndicator" to { settings.setTypingIndicator(true) },
            "setLiveHistory" to { settings.setLiveHistory(LiveHistory.OneDay) },
            "setMeshOn" to { settings.setMeshOn(true) },
            "setMessages" to { notifications.setMessages(true) },
            "setTextOnLockScreen" to { notifications.setTextOnLockScreen(true) },
            "setPalette" to { appearance.setPalette(ColorPalette.Purple) },
            "setWallpaperColors" to { appearance.setWallpaperColors(true) },
            "setPureBlack" to { appearance.setPureBlack(true) },
            "setMessageTextSize" to { appearance.setMessageTextSize(MessageTextSize.Default) },
            "setChatBackground" to { appearance.setChatBackground(ChatBackground.None) },
        )
    }

    /** All of them, so one bad call does not hide the next. */
    private suspend fun Map<String, suspend () -> Any?>.outcomes(): Map<String, String> = mapValues { (_, call) ->
        runCatching { call() }.exceptionOrNull()?.let { it::class.simpleName } ?: "ok"
    }

    @Test
    fun aWriteTheDatabaseRefusesIsNotStoredAndWorksLater() = runTest {
        val calls = App(this).calls()
        disk.full()
        assertEquals(calls.mapValues { "NotStoredException" }, calls.outcomes())
        disk.works()
        assertEquals(calls.mapValues { "ok" }, calls.outcomes())
    }

    /** The reads a caller waits for fail too; one of a setting does not hold them up until the database works. */
    @Test
    fun aReadTheDatabaseRefusesFailsTheCallToo() = runTest {
        val app = App(this)
        val chat = app.withAMessage()
        val calls = mapOf<String, suspend () -> Any?>(
            "messageDetails" to { app.chats.messageDetails(chat, key) },
            "markRead" to { app.history.markRead(chat, key) },
            "setTyping" to { app.chats.setTyping(chat, true) },
        )
        disk.fails = { "SELECT value FROM setting" in it }
        assertEquals(calls.mapValues { "NotStoredException" }, calls.outcomes())
        disk.fails = { it.trimStart().startsWith("SELECT") }
        val more = calls + mapOf(
            "messages" to { app.history.messages(chat, setOf(key)) },
            "voiceContent" to { app.chats.voiceContent(chat, key) },
            "openableFile" to { app.chats.openableFile(chat, key) },
            "sendAgain" to { app.chats.sendAgain(chat, key) },
            "draft" to { app.drafts.draft(chat) },
            "place" to { app.drafts.place(chat) },
            "prepare" to { app.identity.prepare() },
        )
        assertEquals(more.mapValues { "NotStoredException" }, more.outcomes())
        disk.works()
        assertEquals(more.mapValues { "ok" }, more.outcomes())
    }

    /** A wipe seals the database, and a mistake is ours: neither is a phone without room. */
    @Test
    fun aSealedDatabaseAndAMistakeAreNotNotStored() = runTest {
        val app = App(this)
        val calls = app.calls()
        assertFailsWith<IllegalStateException> { stored { error("a mistake") } }
        assertFailsWith<Exception> { app.settings.run { stored { throw Exception("[SQLITE_CONSTRAINT_UNIQUE] failed") } } }
            .also { assertTrue(it !is NotStoredException) }
        assertFailsWith<IllegalStateException> { flow<Int> { error("a mistake") }.shown("read").first() }

        gate.seal()
        for ((name, call) in calls) {
            val e = runCatching { call() }.exceptionOrNull()
            assertTrue(e is CancellationException, "$name: $e")
        }
    }

    /** ADR-052, rule 1: the screen of the wipe must not promise to keep what the wipe may erase. */
    @Test
    fun aChoiceToKeepSavedThatCannotBeReadCountsAsErase() = runTest {
        val app = App(this)
        app.saved.setEraseOnWipe(false)
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { app.saved.eraseOnWipe.collect { seen += it } }
        runCurrent()
        assertEquals(listOf(false), seen)

        disk.fails = { "SELECT value FROM setting" in it }
        app.settings.setTheme(ThemeMode.Dark) // any write of a setting reads them all again
        advanceTimeBy(500)
        assertEquals(listOf(false, true), seen)
        advanceTimeBy(60_000)
        assertTrue(seen.size < 10, "the pause grows: ${seen.size}")
        assertTrue(seen.drop(1).all { it })
        disk.works()
        advanceTimeBy(60_000)
        assertEquals(false, seen.last())
    }

    /** What screens collect: it goes on where it was once the database can be read, and ends no app. */
    @Test
    fun whatAScreenShowsGoesOnAfterAFailedRead() = runTest {
        val app = App(this)
        val chat = app.withAMessage()
        val notes = app.saved.chat()
        val area = app.live.chat()
        val flows: Map<String, Flow<Any?>> = mapOf(
            "chats" to app.chats.chats(),
            "chat" to app.chats.chat(chat),
            "messages" to app.history.history(chat, HistoryPlace.Newest).window,
            "message" to app.history.message(chat, key),
            "search" to app.history.search(chat, "a"),
            "notes" to app.history.history(notes, HistoryPlace.Newest).window,
            "Live entries" to app.history.history(area, HistoryPlace.Newest).window,
            "drafts" to app.drafts.drafts,
            "saved" to app.saved.summary,
            "outbox" to app.outbox.items,
            "peer" to app.peers.peer(alex),
            "peers" to app.peers.peers(setOf(alex)),
            "people" to app.people.people,
            "blocked" to app.blocks.blocked,
            "theme" to app.settings.theme,
            "readReceipts" to app.settings.readReceipts,
            "typingIndicator" to app.settings.typingIndicator,
            "liveHistory" to app.settings.liveHistory,
            "meshOn" to app.settings.meshOn,
            "notify" to app.notifications.messages,
            "lock screen" to app.notifications.textOnLockScreen,
            "appearance" to app.appearance.appearance,
        )
        val seen = mutableMapOf<String, Int>()
        val thrown = mutableListOf<String>()
        disk.fails = { it.trimStart().startsWith("SELECT") }
        flows.forEach { (name, flow) ->
            backgroundScope.launch(CoroutineExceptionHandler { _, e -> thrown += "$name: $e" }) { flow.collect { seen[name] = (seen[name] ?: 0) + 1 } }
        }
        advanceTimeBy(5_000)
        assertEquals(emptyMap(), seen)
        disk.works()
        advanceTimeBy(5_000)
        assertEquals(flows.keys, seen.keys)

        // Shown already, then a write whose read again fails.
        disk.fails = { "media_arrived" in it }
        val before = seen.toMap()
        app.daos.messages.insertIncoming(NewIncoming(ByteArray(16) { 3 }, chat.value, alex.value.toBytes(), 2, 11, 11, "b", 0)) { 11 }
            .let { assertTrue(it) }
        advanceTimeBy(500)
        disk.works()
        advanceTimeBy(5_000)
        assertTrue(seen.getValue("messages") > before.getValue("messages"))
        assertEquals(listOf("a", "b"), app.history.messagesOf(chat).map(ChatMessage::text))
        assertEquals(emptyList(), thrown)
        runCurrent()
    }
}
