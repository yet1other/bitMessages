package com.yet1other.bit.feature.chat.store

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.domain.audio.EncodedVoice
import com.yet1other.bit.domain.chat.ChatDraft
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.chat.EditResult
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.MessagePhoto
import com.yet1other.bit.domain.chat.MessageReactions
import com.yet1other.bit.domain.chat.MessageVoice
import com.yet1other.bit.domain.chat.PhotoAlbum
import com.yet1other.bit.domain.chat.PhotoState
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.chat.VoiceState
import com.yet1other.bit.domain.outbox.OutboxItem
import com.yet1other.bit.domain.outbox.OutboxRepository
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.MessageStatus
import com.yet1other.bit.feature.chat.TestBlocks
import com.yet1other.bit.feature.chat.TestDrafts
import com.yet1other.bit.feature.chat.TestHistory
import com.yet1other.bit.feature.chat.mapper.toModel
import com.yet1other.bit.feature.chat.testChatDrafts
import com.yet1other.bit.feature.chat.testChatPlaces
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ChatStoreTest {

    private val messages = MutableStateFlow(emptyList<ChatMessage>())
    private var commit = CompletableDeferred<SendResult>()
    private val sent = mutableListOf<String>()

    /** Asked to mark as opened, and done with it. */
    private val opened = mutableListOf<ChatId>()
    private val marked = mutableListOf<ChatId>()

    /** Holds every markOpened call until completed, as a busy database does. */
    private var openGate: CompletableDeferred<Unit>? = null
    private val cancelled = mutableListOf<String>()
    private val sentReplyTo = mutableListOf<MessageKey?>()
    private val reacted = mutableListOf<Pair<MessageKey, List<String>>>()
    private val deleted = mutableListOf<Pair<List<MessageKey>, Boolean>>()
    private var refuseDelete = false
    private val voicesSent = mutableListOf<Pair<EncodedVoice, MessageKey?>>()
    private var voiceResult: SendResult = SendResult.Committed
    private val voiceBytes = mutableMapOf<MessageKey, ByteArray>()

    private val edits = mutableListOf<Pair<MessageKey, String>>()
    private var editResult = EditResult.Done
    private var editGate: CompletableDeferred<Unit>? = null

    private var reactionResult: SetReactionsResult = SetReactionsResult.Committed

    /** The chat of every delete and reaction the repository was asked for. */
    private val askedIn = mutableListOf<ChatId>()
    private val typingSent = mutableListOf<Boolean>()
    private var kind: ChatKind = ChatKind.Private("3F2A")
    private val mutedAsked = mutableListOf<Pair<Set<ChatId>, Boolean>>()

    /** Holds every setTyping call until completed, as if messaging were busy. */
    private var typingGate: CompletableDeferred<Unit>? = null
    private var typingInFlight = 0
    private var typingMostInFlight = 0
    private var readAsked = 0
    private var againAsked = 0
    private var filesAsked = 0

    /** No room left on the phone: every write throws and stores nothing. */
    private var full = false

    private fun room() {
        if (full) throw NotStoredException(IllegalStateException())
    }

    private val repository = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = emptyFlow()
        override fun chat(id: ChatId): Flow<ChatHeader?> = header.also { it.value = ChatHeader(id, kind, nearby = true, peer = peer) }
        override suspend fun sendText(chat: ChatId, text: String, replyTo: com.yet1other.bit.domain.chat.MessageKey?): SendResult {
            sent += text
            sentReplyTo += replyTo
            return try {
                commit.await()
            } catch (e: CancellationException) {
                cancelled += text
                throw e
            }
        }
        override suspend fun markOpened(chat: ChatId) {
            opened += chat
            openGate?.await()
            room()
            marked += chat
        }

        override suspend fun setReactions(chat: ChatId, key: MessageKey, emoji: List<String>): SetReactionsResult {
            askedIn += chat
            room()
            reacted += key to emoji
            return reactionResult
        }

        override suspend fun setTyping(chat: com.yet1other.bit.domain.chat.ChatId, typing: Boolean) {
            typingInFlight++
            typingMostInFlight = maxOf(typingMostInFlight, typingInFlight)
            typingGate?.await()
            typingInFlight--
            room()
            typingSent += typing
        }
        override suspend fun setPinned(chats: Set<com.yet1other.bit.domain.chat.ChatId>, on: Boolean) = Unit
        override suspend fun setArchived(chats: Set<com.yet1other.bit.domain.chat.ChatId>, on: Boolean) = Unit
        override suspend fun setMuted(chats: Set<com.yet1other.bit.domain.chat.ChatId>, on: Boolean) {
            room()
            mutedAsked += chats to on
        }
        override suspend fun privateChat(peer: PeerId): ChatId? = room().let { ChatId(7) }
        override suspend fun sendAgain(chat: ChatId, key: MessageKey): SendResult {
            againAsked++
            room()
            return SendResult.Committed
        }
        override suspend fun acceptFile(chat: ChatId, key: MessageKey) {
            filesAsked++
        }
        override suspend fun cancelFile(chat: ChatId, key: MessageKey) {
            filesAsked++
        }
        override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails? = null
        override suspend fun editText(chat: ChatId, key: MessageKey, text: String): EditResult {
            edits += key to text
            editGate?.await()
            room()
            if (editResult == EditResult.Done) {
                messages.value = messages.value.map { if (it.key == key) it.copy(text = text, edited = true) else it }
            }
            return editResult
        }
        override suspend fun sendVoice(chat: ChatId, voice: EncodedVoice, replyTo: MessageKey?): SendResult {
            room()
            voicesSent += voice to replyTo
            return voiceResult
        }
        override suspend fun voiceContent(chat: ChatId, key: MessageKey): ByteArray? = voiceBytes[key]
        override suspend fun deleteMessages(chat: ChatId, keys: List<MessageKey>, forEveryone: Boolean): DeleteMessagesResult {
            room()
            askedIn += chat
            deleted += keys to forEveryone
            return if (refuseDelete) DeleteMessagesResult.NotOwn else DeleteMessagesResult.Committed(keys.size)
        }
    }
    private val history = TestHistory { messages }
    private val outbox = object : OutboxRepository {
        override val items: Flow<List<OutboxItem>> = emptyFlow()
        override suspend fun sendAgain(chat: ChatId, key: MessageKey): SendAgainResult {
            againAsked++
            room()
            return SendAgainResult.Queued
        }
    }
    private val header = MutableStateFlow<ChatHeader?>(null)

    /** Known only where a test needs them. */
    private var peer: Peer? = null
    private val sam = Peer(
        PeerId(0x3F2A_0000_0000_0001), "Sam", Avatar.Shape(0, 0),
        verified = false, favorite = false, blocked = false, lastSeen = null, known = true,
    )
    private val blocks = TestBlocks { _, on -> header.value = header.value?.copy(peer = sam.copy(blocked = on)) }
    private val stored = TestDrafts()
    private var drafts = testChatDrafts(stored)
    private lateinit var sender: ChatSender
    private lateinit var voices: ChatVoices
    private val player = TestAudioPlayer()
    private val voiceNotes = TestVoiceNotes()
    private val voiceDrafts = TestVoiceDrafts()
    private lateinit var store: ChatStore
    private val main = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(main)
        sender = ChatSender(repository, drafts, AppDispatchers())
        voices = testChatVoices(repository, player, voiceNotes, voiceDrafts)
        store = storeFor(ChatId(1))
    }

    @AfterTest
    fun tearDown() {
        store.dispose()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    @Test
    fun aBlockStopsWhatGoesToThePeerAndKeepsTheDraft() {
        messages.value = listOf(message("a", "hi"), message("b", "yo"))
        store.accept(ChatStore.Intent.StartReply(MessageKey("a")))
        store.type("half a th")
        store.accept(ChatStore.Intent.StartEdit(MessageKey("b")))
        header.value = header.value?.copy(peer = sam.copy(blocked = true), typing = true)

        val model = store.state.toModel(TimeZone.UTC, NOW)
        assertTrue(model.composer.blocked)
        assertFalse(model.composer.canSend || model.composer.canAttach || model.canReply || model.canReact || model.typing)
        assertEquals(ChatComponent.Voice.None, model.composer.voice)
        assertEquals(ChatComponent.Reach.OutOfRange(lastSeen = null), model.reach)
        assertNull(store.state.editing)
        assertEquals(false, typingSent.last())

        val labels = labelsOf(store)
        store.accept(ChatStore.Intent.Send)
        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "\uD83D\uDC4D"))
        store.accept(ChatStore.Intent.StartEdit(MessageKey("b")))
        store.accept(ChatStore.Intent.SendAgain(MessageKey("b")))
        store.accept(ChatStore.Intent.AcceptFile(MessageKey("a")))
        store.accept(ChatStore.Intent.CancelFile(MessageKey("a")))
        store.accept(ChatStore.Intent.Delete(listOf(MessageKey("b")), forEveryone = true))
        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.DeleteRefused), labels)
        assertEquals(0, filesAsked + sent.size + reacted.size + againAsked + deleted.size)
        assertNull(store.state.editing)

        store.accept(ChatStore.Intent.Delete(listOf(MessageKey("b")), forEveryone = false))
        assertEquals(listOf(listOf(MessageKey("b")) to false), deleted, "on this phone it still can")

        store.accept(ChatStore.Intent.Unblock(sam.id))
        assertFalse(store.state.toModel(TimeZone.UTC, NOW).composer.blocked)
        assertEquals("half a th" to MessageKey("a"), store.state.text to store.state.replyTo)
        assertTrue(store.state.canSend)
    }

    @Test
    fun aNoteRecordedWhenTheBlockCameIsNotSent() {
        header.value = header.value?.copy(peer = sam.copy(blocked = true))
        store.accept(ChatStore.Intent.SendVoice("draft-x"))

        assertEquals(0, voicesSent.size)
        assertEquals(listOf("draft-x"), voiceDrafts.deleted)
    }

    @Test
    fun beforeTheHeaderIsKnownNothingCanBeWritten() {
        header.value = null
        store.type("hi")

        val model = store.state.toModel(TimeZone.UTC, NOW)
        assertNull(model.kind, "no composer is drawn")
        assertFalse(model.composer.canSend || model.composer.canAttach || model.canReact)
        store.accept(ChatStore.Intent.Send)
        assertEquals(0, sent.size)
    }

    @Test
    fun anUnblockThatWasNotStoredSaysSo() {
        val labels = labelsOf(store)
        blocks.stores = false

        store.accept(ChatStore.Intent.Unblock(sam.id))

        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.NotSaved), labels)
    }

    @Test
    fun setMutedMutesThisChatAndOnlyAKindThatCanBeMuted() {
        store.accept(ChatStore.Intent.SetMuted(on = true))
        assertEquals(listOf(setOf(ChatId(1)) to true), mutedAsked)

        store.dispose()
        kind = ChatKind.Saved
        store = storeFor(ChatId(2))
        store.accept(ChatStore.Intent.SetMuted(on = true))

        assertEquals(listOf(setOf(ChatId(1)) to true), mutedAsked, "Saved messages cannot be muted")
    }

    @Test
    fun clearHistoryDeletesEveryMessageOnThisPhoneAndSavedIsNotCleared() {
        messages.value = listOf(message("a", "hi"), message("b", "yo"))
        store.accept(ChatStore.Intent.ClearHistory)
        assertEquals(listOf(ChatId(1)), history.cleared)

        store.dispose()
        kind = ChatKind.Saved
        store = storeFor(ChatId(2))
        store.accept(ChatStore.Intent.ClearHistory)

        assertEquals(listOf(ChatId(1)), history.cleared, "Saved messages has no Clear history")
    }

    @Test
    fun closingTheChatRightAfterTheConfirmStillClearsIt() {
        messages.value = listOf(message("a", "hi"), message("b", "yo"))
        val gate = CompletableDeferred<Unit>()
        history.onClear = { gate.await() }
        store.accept(ChatStore.Intent.ClearHistory)

        store.dispose()
        gate.complete(Unit)

        assertEquals(listOf(ChatId(1)), history.cleared)
    }

    @Test
    fun theDraftStaysUntilTheCommitThenClears() {
        store.type("hello")
        assertTrue(store.state.toModel(TimeZone.UTC, NOW).composer.canSend)

        store.accept(ChatStore.Intent.Send)
        assertEquals("hello", store.state.text, "not committed yet")
        assertFalse(store.state.toModel(TimeZone.UTC, NOW).composer.canSend, "one send at a time")

        commit.complete(SendResult.Committed)
        assertEquals("", store.state.text)
        assertEquals(listOf("hello"), sent)
    }

    private val wave = "\uD83D\uDC4B"

    @Test
    fun twoTapsOnTheWaveSendOneMessageAndLeaveTheDraft() {
        // The draft may even be the same emoji.
        store.type(wave)
        store.accept(ChatStore.Intent.Greet)
        store.accept(ChatStore.Intent.Greet)
        commit.complete(SendResult.Committed)
        // Stored, and the list does not show it yet.
        store.accept(ChatStore.Intent.Greet)

        assertEquals(listOf(wave), sent)
        assertEquals(listOf<MessageKey?>(null), sentReplyTo)
        assertEquals(wave, store.state.text)
        assertEquals(wave, draftOf(ChatId(1)))

        messages.value = listOf(message("w", wave))
        assertNull(store.state.toModel(TimeZone.UTC, NOW).greeting)
        store.accept(ChatStore.Intent.Greet)
        assertEquals(1, sent.size)
    }

    @Test
    fun aWaveGoesOnWhenTheChatClosesAndTheNextVisitLeavesTheDraftToo() {
        store.type(wave)
        store.accept(ChatStore.Intent.Greet)
        store.dispose()
        store = storeFor(ChatId(1))
        store.accept(ChatStore.Intent.Greet)
        commit.complete(SendResult.Committed)

        assertEquals(listOf(wave), sent)
        assertEquals(wave, store.state.text)
        assertEquals(wave, draftOf(ChatId(1)))
    }

    @Test
    fun aWaveThatWasNotSentSaysSoAndCanBeTappedAgain() {
        val labels = labelsOf(store)
        store.accept(ChatStore.Intent.Greet)
        commit.complete(SendResult.NoSuchChat)

        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.GreetingRefused), labels)
        assertEquals(wave, store.state.toModel(TimeZone.UTC, NOW).greeting)
        store.accept(ChatStore.Intent.Greet)
        assertEquals(listOf(wave, wave), sent)
    }

    @Test
    fun aWaveWaitsForATextThatIsOnItsWay() {
        store.type("hello")
        store.accept(ChatStore.Intent.Send)
        store.accept(ChatStore.Intent.Greet)

        assertEquals(listOf("hello"), sent)
    }

    @Test
    fun onlyAKindThatGreetsHasTheWave() {
        assertEquals(wave, store.state.toModel(TimeZone.UTC, NOW).greeting)
        for (other in listOf(ChatKind.Saved, ChatKind.Live)) {
            store.dispose()
            kind = other
            store = storeFor(ChatId(2))
            store.accept(ChatStore.Intent.Greet)

            assertNull(store.state.toModel(TimeZone.UTC, NOW).greeting)
        }
        assertEquals(emptyList(), sent)
    }

    /** An empty start is not an empty chat: neither the card nor the wave may flash. */
    @Test
    fun beforeTheMessagesAreThereNothingIsOffered() {
        val header = ChatHeader(ChatId(1), ChatKind.Private("3F2A"), nearby = true)
        val loading = ChatStore.State(header = header).toModel(TimeZone.UTC, NOW)
        assertFalse(loading.loaded)
        assertNull(loading.greeting)

        val empty = ChatStore.State(header = header, loaded = true).toModel(TimeZone.UTC, NOW)
        assertTrue(empty.loaded)
        assertEquals(wave, empty.greeting)
        assertFalse(ChatStore.State(loaded = true).toModel(TimeZone.UTC, NOW).loaded, "the kind is not known")
    }

    @Test
    fun aFailedCommitKeepsTheDraft() {
        store.type("hello")
        store.accept(ChatStore.Intent.Send)

        commit.complete(SendResult.NoSuchChat)

        assertEquals("hello", store.state.text)
        assertTrue(store.state.toModel(TimeZone.UTC, NOW).composer.canSend)
    }

    @Test
    fun theDraftIsThereWhenTheChatOpensAgain() {
        store.type("half a sent")
        store.dispose()

        store = storeFor(ChatId(1))

        assertEquals("half a sent", store.state.text)
    }

    /** What the composer of the chat would have now. */
    private fun draftOf(chat: ChatId): String = runBlocking { drafts.load(chat).text }

    @Test
    fun aTextFromOutsideTheChatGoesAfterTheDraftAndIntoAnOpenComposer() {
        store.type("half a sentence")
        store.accept(ChatStore.Intent.StartReply(MessageKey("a")))

        assertTrue(runBlocking { drafts.add(ChatId(1), "from a notification") })
        assertTrue(runBlocking { drafts.add(ChatId(2), "alone") })

        assertEquals("half a sentence\nfrom a notification", store.state.text)
        assertEquals("half a sentence\nfrom a notification", stored.drafts.value.getValue(ChatId(1)).text)
        assertEquals("alone", stored.drafts.value.getValue(ChatId(2)).text)
        assertEquals(store.state.replyTo, stored.drafts.value.getValue(ChatId(1)).replyTo)
    }

    @Test
    fun aTextFromOutsideTheChatIsNotStoredOnAFullPhoneAndLeavesTheDraft() {
        val before = ChatDraft("half a sentence", null, NOW)
        stored.drafts.value = mapOf(ChatId(2) to before)
        stored.full = true

        assertFalse(runBlocking { drafts.add(ChatId(2), "from a notification") })
        stored.full = false
        assertTrue(runBlocking { drafts.add(ChatId(2), "again") })

        assertEquals("half a sentence\nagain", stored.drafts.value.getValue(ChatId(2)).text, "what could not be read was not replaced")
    }

    @Test
    fun aTextFromOutsideTheChatThatCouldOnlyBeReadIsNotStored() {
        store.type("half")
        stored.full = true

        assertFalse(runBlocking { drafts.add(ChatId(1), "a reply") })

        assertEquals("half\na reply", store.state.text)
    }

    /** The process ends, and the next one has only what was stored. */
    private fun restart() {
        store.dispose()
        drafts = testChatDrafts(stored)
        sender = ChatSender(repository, drafts, AppDispatchers())
    }

    private fun pass(ms: Long) = main.scheduler.advanceTimeBy(ms)

    @Test
    fun theTextAndTheReplyAreThereAfterARestartInEveryKindOfChat() {
        messages.value = listOf(message("a", "hi"), message("b", "yo"))
        for (chat in listOf(ChatKind.Private("3F2A"), ChatKind.Saved, ChatKind.Live)) {
            kind = chat
            restart()
            store = storeFor(ChatId(1))
            store.type("half a $chat")
            store.accept(ChatStore.Intent.StartReply(MessageKey("a")))
            store.accept(ChatStore.Intent.Visible(false))

            restart()
            store = storeFor(ChatId(1))

            assertEquals("half a $chat" to MessageKey("a"), store.state.text to store.state.replyTo)
        }
    }

    /** The reply may be far above what the chat opens with. */
    @Test
    fun aReplyOutOfTheWindowIsRestoredAndOneThatIsGoneIsNot() {
        history.side = 2
        messages.value = List(10) { message("m$it", "text $it").copy(at = NOW + it.seconds) }
        val one = MessageKey("m0")
        stored.drafts.value = mapOf(ChatId(1) to ChatDraft("to the first", one, NOW), ChatId(2) to ChatDraft("to nobody", MessageKey("gone"), NOW))

        restart()
        store = storeFor(ChatId(1))
        assertTrue(store.state.messages.none { it.key == one })
        assertEquals("text 0", store.state.message(one)?.text)
        assertEquals(one, store.state.replyTo)

        store.dispose()
        store = storeFor(ChatId(2))
        assertEquals("to nobody" to null, store.state.text to store.state.replyTo)
    }

    @Test
    fun typingIsStoredAfterAPauseAndAtOnceWhenTheChatIsLeft() {
        for (text in listOf("h", "he", "hel")) {
            store.type(text)
            pass(300)
        }
        assertEquals(emptyList(), stored.writes)
        pass(300)
        assertEquals(listOf<String?>("hel"), stored.writes)

        store.type("hello")
        store.accept(ChatStore.Intent.Visible(false))
        assertEquals(listOf<String?>("hel", "hello"), stored.writes)
        pass(1_000)
        assertEquals(2, stored.writes.size, "the pause has nothing left to store")
    }

    /** Also when the chat closes in the middle of the pause. */
    @Test
    fun theStoreOfADraftOutlivesTheChat() {
        store.type("hello")
        store.dispose()
        pass(600)

        assertEquals(listOf<String?>("hello"), stored.writes)
    }

    @Test
    fun aLateStoreNeverBringsASentTextBack() {
        // Only the first write is slow: one that did not wait for it would be overwritten by it.
        val gate = CompletableDeferred<Unit>()
        stored.onWrite = {
            stored.onWrite = {}
            gate.await()
        }
        store.type("hello")
        store.accept(ChatStore.Intent.Visible(false))
        store.accept(ChatStore.Intent.Send)
        commit.complete(SendResult.Committed)
        gate.complete(Unit)
        pass(1_000)

        assertEquals(listOf("hello", null), stored.writes)
        restart()
        store = storeFor(ChatId(1))
        assertEquals("", store.state.text)
    }

    /** The chat is opened again, and reads its draft while the text of the last visit is stored as a message. */
    @Test
    fun aDraftReadWhileItIsSentIsNotRestored() {
        store.type("hello")
        store.accept(ChatStore.Intent.Visible(false))
        store.accept(ChatStore.Intent.Send)
        store.dispose()
        val gate = CompletableDeferred<Unit>()
        stored.onRead = {
            stored.onRead = {}
            gate.await()
        }
        store = storeFor(ChatId(1))

        commit.complete(SendResult.Committed)
        gate.complete(Unit)

        assertEquals("", store.state.text)
        assertTrue(stored.drafts.value.isEmpty())
    }

    @Test
    fun whatIsTypedBeforeTheDraftIsReadStays() {
        restart()
        stored.drafts.value = mapOf(ChatId(1) to ChatDraft("old", null, NOW))
        val gate = CompletableDeferred<Unit>()
        stored.onRead = { gate.await() }
        store = storeFor(ChatId(1))

        store.type("new")
        gate.complete(Unit)

        assertEquals("new", store.state.text)
    }

    @Test
    fun aPhoneWithoutRoomKeepsTheTextInTheComposerAndStoresItLater() {
        stored.full = true
        store.type("hello")
        store.accept(ChatStore.Intent.Visible(false))
        assertEquals("hello", store.state.text)

        store.dispose()
        store = storeFor(ChatId(1))
        assertEquals("hello", store.state.text, "another visit has it too")

        stored.full = false
        store.accept(ChatStore.Intent.Visible(false))
        assertEquals("hello", stored.drafts.value[ChatId(1)]?.text)
    }

    @Test
    fun anEmptyComposerLeavesNoDraft() {
        messages.value = listOf(message("a", "hi"))
        store.type("hello")
        store.accept(ChatStore.Intent.StartReply(MessageKey("a")))
        store.accept(ChatStore.Intent.Visible(false))
        store.type(" ")
        store.accept(ChatStore.Intent.CancelReply)
        store.accept(ChatStore.Intent.Visible(false))

        assertTrue(stored.drafts.value.isEmpty())
    }

    @Test
    fun eachChatKeepsItsOwnDraft() {
        store.type("to one")

        val other = storeFor(ChatId(2))
        other.type("to two")
        other.dispose()

        assertEquals("to one", draftOf(ChatId(1)))
        assertEquals("to two", draftOf(ChatId(2)))
    }

    @Test
    fun aChatIsMarkedAsOpenedEachTimeItOpens() {
        assertEquals(listOf(ChatId(1)), marked)
        store.dispose()
        store = storeFor(ChatId(2))
        assertEquals(listOf(ChatId(1), ChatId(2)), marked)
    }

    @Test
    fun aChatClosedAtOnceIsMarkedAsOpenedAllTheSame() {
        store.dispose()
        val gate = CompletableDeferred<Unit>().also { openGate = it }
        store = storeFor(ChatId(2))
        store.dispose()

        gate.complete(Unit)
        assertEquals(listOf(ChatId(1), ChatId(2)), marked)
    }

    /** The clean-up of strangers must not take the chat away between the tap on Send and the store of the text. */
    @Test
    fun whatIsSentWaitsForTheMarkAndTheComposerDoesNot() {
        store.dispose()
        val gate = CompletableDeferred<Unit>().also { openGate = it }
        store = storeFor(ChatId(2))
        store.type("hello")
        assertEquals("hello", store.state.text)
        assertTrue(store.state.canSend)

        store.accept(ChatStore.Intent.Send)
        store.accept(ChatStore.Intent.SendVoice("draft-x"))
        assertEquals(emptyList(), sent)
        assertEquals(emptyList(), voicesSent)

        gate.complete(Unit)
        assertEquals(ChatId(2), marked.last())
        assertEquals(listOf("hello"), sent)
        assertEquals(1, voicesSent.size)
    }

    @Test
    fun aMarkThatFailsDoesNotLockTheChat() {
        store.dispose()
        val gate = CompletableDeferred<Unit>().also { openGate = it }
        store = storeFor(ChatId(2))
        store.type("hello")
        store.accept(ChatStore.Intent.Send)
        gate.completeExceptionally(NotStoredException(IllegalStateException()))

        assertEquals(listOf("hello"), sent)
        commit.complete(SendResult.Committed)
        assertEquals("", store.state.text)

        store.dispose()
        store = storeFor(ChatId(2))
        assertEquals(3, opened.size, "the next open tries again")
    }

    /** The text is the draft or in the history at every moment, and goes once. */
    @Test
    fun aSendGoesOnWhenTheChatClosesAndIsTheDraftUntilStored() {
        store.type("hello")
        store.accept(ChatStore.Intent.Send)
        store.dispose()
        assertEquals("hello", draftOf(ChatId(1)), "not stored yet")

        commit.complete(SendResult.Committed)
        assertEquals("", draftOf(ChatId(1)))

        store = storeFor(ChatId(1))
        assertEquals("", store.state.text)
        assertEquals(listOf("hello"), sent)
        assertEquals(emptyList(), cancelled)
    }

    @Test
    fun aChatOpenedAgainWhileItsTextIsSentDoesNotSendItTwice() {
        store.type("hello")
        store.accept(ChatStore.Intent.Send)
        store.dispose()

        store = storeFor(ChatId(1))
        assertEquals("hello", store.state.text)
        assertFalse(store.state.canSend)
        store.accept(ChatStore.Intent.Send)
        assertEquals(listOf("hello"), sent)

        commit.complete(SendResult.Committed)
        assertEquals("", store.state.text)
        assertFalse(store.state.committing)
    }

    @Test
    fun whatWasTypedWhileATextIsSentStaysTheDraft() {
        store.type("hello")
        store.accept(ChatStore.Intent.Send)
        store.type("and more")
        store.dispose()
        commit.complete(SendResult.Committed)

        assertEquals("and more", draftOf(ChatId(1)))
    }

    @Test
    fun aSendRefusedOrFailedAfterTheChatClosedLeavesTheDraft() {
        for (end in listOf<(CompletableDeferred<SendResult>) -> Unit>({ it.complete(SendResult.NoSuchChat) }, { it.completeExceptionally(NotStoredException(IllegalStateException())) })) {
            commit = CompletableDeferred()
            store.type("hello")
            store.accept(ChatStore.Intent.Send)
            store.dispose()
            end(commit)

            store = storeFor(ChatId(1))
            assertEquals("hello", store.state.text)
            assertTrue(store.state.canSend)
        }
    }

    /** The database was closed under it (a wipe), or the call itself was cancelled: Send must not stay off. */
    @Test
    fun aCancelledSendKeepsTheTextAndCanBeSentAgain() {
        store.type("hello")
        store.accept(ChatStore.Intent.Send)
        commit.completeExceptionally(CancellationException())

        assertEquals("hello", store.state.text)
        assertTrue(store.state.canSend)
        store.dispose()
        store = storeFor(ChatId(1))
        assertEquals("hello", store.state.text)
        assertTrue(store.state.canSend)
    }

    @Test
    fun aFailedCommitKeepsTheDraftForNextTime() {
        store.type("hello")
        store.accept(ChatStore.Intent.Send)
        commit.complete(SendResult.NoSuchChat)
        store.dispose()

        store = storeFor(ChatId(1))

        assertEquals("hello", store.state.text)
    }

    @Test
    fun blankTextCannotBeSent() {
        store.type("   ")
        store.accept(ChatStore.Intent.Send)

        assertEquals(emptyList(), sent)
    }

    @Test
    fun messagesKeepTheirOrderAndOwnStatus() {
        val at = Instant.parse("2026-11-27T14:04:00Z")
        messages.value = listOf(
            ChatMessage(MessageKey("a"), "hi", mine = false, status = null, at = at),
            ChatMessage(MessageKey("b"), "yo", mine = true, status = DeliveryStatus.Delivered, at = at),
        )

        val model = store.state.toModel(TimeZone.UTC, NOW)
        val rows = model.items.filterIsInstance<ChatComponent.Item.Message>()

        assertEquals("3F2A", model.peer.name.code)
        assertEquals(listOf(null, MessageStatus.Delivered), rows.map { it.status })
        assertEquals("14:04", rows[1].time)
    }

    @Test
    fun aToggleStartsSelectionAndASecondOneEndsIt() {
        messages.value = listOf(message("a", "hi"), message("b", "yo"))

        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("b")))
        assertEquals(setOf(MessageKey("b")), store.state.selection)
        assertEquals(1, store.state.toModel(TimeZone.UTC, NOW).selection?.count)

        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("b")))
        assertEquals(emptySet(), store.state.selection)
        assertNull(store.state.toModel(TimeZone.UTC, NOW).selection)
    }

    @Test
    fun anUnknownMessageIsNotSelected() {
        messages.value = listOf(message("a", "hi"))

        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("zz")))

        assertEquals(emptySet(), store.state.selection)
    }

    @Test
    fun clearEndsSelection() {
        messages.value = listOf(message("a", "hi"), message("b", "yo"))
        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("a")))
        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("b")))

        store.accept(ChatStore.Intent.ClearSelection)

        assertEquals(emptySet(), store.state.selection)
    }

    @Test
    fun aMessageThatIsGoneLeavesTheSelection() {
        messages.value = listOf(message("a", "hi"), message("b", "yo"))
        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("a")))
        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("b")))

        messages.value = listOf(message("b", "yo"))

        assertEquals(setOf(MessageKey("b")), store.state.selection)
    }

    @Test
    fun copyTakesTheSelectedTextsInListOrder() {
        messages.value = listOf(message("a", "first"), message("b", "second"), message("c", "third"))
        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("c")))
        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("a")))

        val selection = store.state.toModel(TimeZone.UTC, NOW).selection

        assertEquals("first\nthird", selection?.copyText)
        assertEquals(
            listOf(ChatComponent.SelectionAction.Copy, ChatComponent.SelectionAction.Forward, ChatComponent.SelectionAction.Delete),
            selection?.actions,
        )
    }

    @Test
    fun deleteEndsSelectionDropsAReplyToADeletedMessageAndAsksTheRepository() {
        messages.value = listOf(message("a", "first"), message("b", "second"))
        store.accept(ChatStore.Intent.StartReply(MessageKey("a")))
        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("a")))

        store.accept(ChatStore.Intent.Delete(listOf(MessageKey("a")), forEveryone = true))

        assertEquals(emptySet(), store.state.selection)
        assertEquals(null, store.state.replyTo)
        assertEquals(listOf(listOf(MessageKey("a")) to true), deleted)
        assertEquals(listOf(ChatId(1)), askedIn, "in this chat")
    }

    @Test
    fun selectionKeepsTheDraft() {
        messages.value = listOf(message("a", "hi"))
        store.type("draft")

        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("a")))
        store.accept(ChatStore.Intent.ClearSelection)

        assertEquals("draft", store.state.text)
    }

    @Test
    fun aQueryBeforeTheSearchIsOpenIsIgnored() {
        messages.value = listOf(message("a", "gate"))

        store.accept(ChatStore.Intent.ChangeQuery("gate"))

        assertNull(store.state.search)
    }

    @Test
    fun theCurrentMatchStaysWhenMessagesArriveAndMovesWhenItIsGone() {
        messages.value = listOf(message("a", "north gate"), message("b", "east gate"), message("c", "tent"))
        store.accept(ChatStore.Intent.OpenSearch)
        store.accept(ChatStore.Intent.ChangeQuery("GATE"))
        main.scheduler.advanceTimeBy(300)
        store.accept(ChatStore.Intent.SearchOlder)
        assertEquals(MessageKey("a"), store.state.search?.current)

        messages.value = messages.value + message("d", "the gate again")
        assertEquals(MessageKey("a"), store.state.search?.current, "a new match does not move the view")
        assertEquals(3, store.state.toModel(TimeZone.UTC, NOW).search?.count)
        assertEquals(3, store.state.toModel(TimeZone.UTC, NOW).search?.position)

        messages.value = messages.value.filter { it.key != MessageKey("a") }
        assertEquals(MessageKey("d"), store.state.search?.current, "the newest match takes a gone one's place")
    }

    @Test
    fun theSearchKeepsTheDraft() {
        messages.value = listOf(message("a", "hi"))
        store.type("draft")

        store.accept(ChatStore.Intent.OpenSearch)
        store.accept(ChatStore.Intent.ChangeQuery("hi"))
        store.accept(ChatStore.Intent.CloseSearch)

        assertEquals("draft", store.state.text)
        assertNull(store.state.search)
    }

    /** What the screen does once the list has its first messages. */
    private fun placeAndShow(key: String) {
        store.state.place?.let { store.accept(ChatStore.Intent.Placed(it.move)) }
        store.accept(ChatStore.Intent.Shown(MessageKey(key), MessageKey(key)))
    }

    private fun storeFor(chat: ChatId): ChatStore = ChatStoreFactory(DefaultStoreFactory(), repository, history, drafts, sender, voices, ChatClearer(history, AppDispatchers()), ChatEditor(repository, AppDispatchers()), ChatOpener(repository, AppDispatchers()), outbox, testChatPlaces(), blocks).create(chat)

    @Test
    fun typingFollowsTheComposerAndStopsWhenTheChatLeaves() {
        store.type("h")
        store.type("hi")
        store.type("  ")
        store.type("hey")
        store.accept(ChatStore.Intent.Visible(false))

        assertEquals(listOf(true, true, false, true, false), typingSent, "messaging drops repeats")
    }

    @Test
    fun typingChangesGoOneAtATimeAndTheNewestWins() {
        val gate = CompletableDeferred<Unit>()
        typingGate = gate
        store.type("h") // in flight
        store.type("")
        store.type("hi")
        store.type("") // only this one waits

        gate.complete(Unit)

        assertEquals(1, typingMostInFlight, "never two at once")
        assertEquals(listOf(true, false), typingSent, "the start, then the newest change")
    }

    private fun message(key: String, text: String) =
        ChatMessage(MessageKey(key), text, mine = true, status = DeliveryStatus.Sent, at = NOW)

    private companion object {
        val NOW: Instant = Instant.parse("2026-11-27T15:00:00Z")
    }

    @Test
    fun aReplyGoesWithTheMessageAndEndsWithTheCommit() {
        messages.value = listOf(message("a", "lunch?"))
        store.accept(ChatStore.Intent.StartReply(MessageKey("a")))
        assertEquals(
            ChatComponent.Quote(MessageKey("a"), mine = true, body = ChatComponent.Body.Text("lunch?")),
            store.state.toModel(TimeZone.UTC, NOW).composer.reply,
        )

        store.type("yes")
        store.accept(ChatStore.Intent.Send)
        commit.complete(SendResult.Committed)

        assertEquals(listOf<MessageKey?>(MessageKey("a")), sentReplyTo)
        assertNull(store.state.replyTo)
    }

    @Test
    fun aReplyCanBeCancelledAndOnlyNamesAMessageOfThisChat() {
        messages.value = listOf(message("a", "lunch?"))
        store.accept(ChatStore.Intent.StartReply(MessageKey("zz")))
        assertNull(store.state.replyTo)

        store.accept(ChatStore.Intent.StartReply(MessageKey("a")))
        store.accept(ChatStore.Intent.CancelReply)
        assertNull(store.state.replyTo)
    }

    @Test
    fun aReplyToAMessageThatIsGoneIsDropped() {
        messages.value = listOf(message("a", "lunch?"))
        store.accept(ChatStore.Intent.StartReply(MessageKey("a")))

        messages.value = emptyList()

        assertNull(store.state.replyTo)
    }

    @Test
    fun aReactionIsAddedAfterYoursAndRemovedWhenItIsYours() {
        messages.value = listOf(message("a", "lunch?").copy(reactions = MessageReactions(listOf("😂"), listOf("👍"), emptySet())))

        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "🔥"))
        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "👍"))
        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("gone"), "👍"))

        assertEquals(
            listOf(MessageKey("a") to listOf("👍", "🔥"), MessageKey("a") to emptyList()),
            reacted,
            "the whole set each time; the peer's 😂 is not yours to send",
        )
    }

    @Test
    fun aNinthReactionIsRefusedOnceWithAReasonAndNotSent() {
        val eight = listOf("👍", "❤️", "😂", "😮", "😢", "🙏", "🔥", "🎉")
        messages.value = listOf(message("a", "lunch?").copy(reactions = MessageReactions(emptyList(), eight, emptySet())))
        val labels = labelsOf(store)

        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "👀"))

        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.ReactionLimitReached), labels, "one refusal per refused tap")
        assertTrue(reacted.isEmpty(), "nothing goes to the repository")

        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "🎉"))

        assertEquals(listOf(MessageKey("a") to eight.dropLast(1)), reacted, "removing one of yours always works")
        assertEquals(1, labels.size, "a removal says nothing")
    }

    @Test
    fun theEighthReactionIsAddedWithoutARefusal() {
        val seven = listOf("👍", "❤️", "😂", "😮", "😢", "🙏", "🔥")
        messages.value = listOf(message("a", "lunch?").copy(reactions = MessageReactions(emptyList(), seven, emptySet())))
        val labels = labelsOf(store)

        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "🎉"))

        assertEquals(listOf(MessageKey("a") to seven + "🎉"), reacted)
        assertTrue(labels.isEmpty())
    }

    @Test
    fun theLimitIsTheDomainConstant() {
        val full = (1..MessageReactions.MAX_PER_PERSON).map { "e$it" }
        messages.value = listOf(message("a", "lunch?").copy(reactions = MessageReactions(emptyList(), full, emptySet())))
        val labels = labelsOf(store)

        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "👀"))

        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.ReactionLimitReached), labels)
        assertTrue(reacted.isEmpty())
    }

    @Test
    fun onlyInvalidReactionsAreToldAndEveryCallNamesThisChat() {
        messages.value = listOf(message("a", "lunch?"))
        val labels = labelsOf(store)

        for (quiet in listOf(SetReactionsResult.Committed, SetReactionsResult.Unchanged, SetReactionsResult.NoSuchMessage)) {
            reactionResult = quiet
            store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "👍"))
        }
        assertTrue(labels.isEmpty())

        reactionResult = SetReactionsResult.Invalid
        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "👍"))
        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.ReactionRefused), labels)
        assertEquals(List(4) { ChatId(1) }, askedIn)
    }

    @Test
    fun aRefusedDeleteForEveryoneSaysSoAndACommittedOneSaysNothing() {
        messages.value = listOf(message("a", "one"), message("b", "two"))
        val labels = labelsOf(store)

        store.accept(ChatStore.Intent.Delete(listOf(MessageKey("a")), forEveryone = true))
        assertTrue(labels.isEmpty())

        refuseDelete = true
        store.accept(ChatStore.Intent.Delete(listOf(MessageKey("b")), forEveryone = true))
        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.DeleteRefused), labels)
    }

    @Test
    fun aRecordedNoteIsSentWithTheReplyAndItsDraftDeleted() {
        messages.value = listOf(message("a", "lunch?"))
        store.accept(ChatStore.Intent.StartReply(MessageKey("a")))

        store.accept(ChatStore.Intent.SendVoice("draft-x"))

        assertEquals(listOf<MessageKey?>(MessageKey("a")), voicesSent.map { it.second })
        assertEquals(4_000, voicesSent.single().first.durationMs)
        assertEquals(listOf("draft-x"), voiceDrafts.deleted)
        assertNull(store.state.replyTo, "the reply ends with the commit")
    }

    @Test
    fun aNoteThatDoesNotEncodeIsNotSentAndSaysSo() {
        voiceNotes.encoded = null
        val labels = labelsOf(store)

        store.accept(ChatStore.Intent.SendVoice("draft-x"))

        assertTrue(voicesSent.isEmpty())
        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.VoiceSendRefused), labels)
        assertEquals(listOf("draft-x"), voiceDrafts.deleted, "the draft goes either way")
    }

    @Test
    fun aRefusedNoteSaysSo() {
        voiceResult = SendResult.NotAllowed
        val labels = labelsOf(store)

        store.accept(ChatStore.Intent.SendVoice("draft-x"))

        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.VoiceSendRefused), labels)
    }

    @Test
    fun theCirclePlaysANoteThenPausesItAndMarksItPlayed() {
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 2))
        voiceBytes[MessageKey("v")] = byteArrayOf(9)

        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("v")))

        assertEquals(ChatStore.Playback(MessageKey("v"), 0, playing = true), store.state.playback)
        assertTrue(MessageKey("v") in store.state.played)
        assertEquals(1, player.started.size)
        assertEquals(listOf(4_000L), voiceNotes.decodedFor, "decoded no longer than its message says")

        player.position = 1_500
        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("v")))

        assertEquals(ChatStore.Playback(MessageKey("v"), 1_500, playing = false), store.state.playback)
        assertFalse(player.isPlaying())
        val body = store.state.toModel(TimeZone.UTC, NOW).items
            .filterIsInstance<ChatComponent.Item.Message>().single().body as ChatComponent.Body.Voice
        assertEquals("0:02", body.position)
        assertFalse(body.playing)
    }

    @Test
    fun anIncomingNoteSaysHowManyPartsAreHereOrThatItWasNotReceived() {
        messages.value = listOf(
            voiceMessage("r", partsHere = 3, parts = 12),
            voiceMessage("b", partsHere = 3, parts = 12, state = VoiceState.Broken),
            voiceMessage("c", partsHere = 12, parts = 12),
        )

        val arrivals = store.state.toModel(TimeZone.UTC, NOW).items.filterIsInstance<ChatComponent.Item.Message>()
            .map { (it.body as ChatComponent.Body.Voice).arrival }

        assertEquals(
            listOf(ChatComponent.Arrival.Partly(3, 12), ChatComponent.Arrival.NotReceived, null),
            arrivals,
        )
    }

    @Test
    fun aNoteTheOutboxGaveUpOnShowsNotDelivered() {
        messages.value = listOf(ChatMessage(MessageKey("f"), "", mine = true, status = DeliveryStatus.Failed, at = NOW))

        val item = store.state.toModel(TimeZone.UTC, NOW).items.filterIsInstance<ChatComponent.Item.Message>().single()

        assertEquals(MessageStatus.Failed, item.status)
        assertEquals(ChatComponent.Note.Failed, item.note)
        assertTrue(item.sendAgain)
    }

    @Test
    fun aFailedMessageCanBeSentAgainFor30Days() {
        messages.value = listOf(29, 31).map { days ->
            ChatMessage(MessageKey("$days"), "hi", mine = true, status = DeliveryStatus.Failed, at = NOW - days.days)
        } + ChatMessage(MessageKey("live"), "hi", mine = true, status = null, at = NOW - 31.days, notSent = true)

        val items = store.state.toModel(TimeZone.UTC, NOW).items.filterIsInstance<ChatComponent.Item.Message>()

        assertEquals(
            listOf(ChatComponent.Note.Failed to true, ChatComponent.Note.TooOldToSendAgain to false, ChatComponent.Note.NotSent to true),
            items.map { it.note to it.sendAgain },
        )
    }

    @Test
    fun contentThisBuildCannotOpenAsksForAnUpdateAndNeitherPlaysNorCopies() {
        messages.value = listOf(ChatMessage(MessageKey("u"), "", mine = false, status = null, at = NOW, needsUpdate = true))

        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("u")))
        store.accept(ChatStore.Intent.ToggleSelection(MessageKey("u")))

        assertTrue(player.started.isEmpty())
        val model = store.state.toModel(TimeZone.UTC, NOW)
        assertEquals(ChatComponent.Body.NeedsUpdate, model.items.filterIsInstance<ChatComponent.Item.Message>().single().body)
        assertEquals(listOf(ChatComponent.SelectionAction.Delete), model.selection?.actions)
    }

    @Test
    fun aNoteWithNothingHereYetSaysSoAndABrokenOneCannotPlay() {
        messages.value = listOf(
            voiceMessage("v", partsHere = 0, parts = 3),
            voiceMessage("b", partsHere = 1, parts = 3, state = VoiceState.Broken),
        )
        val labels = labelsOf(store)

        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("v")))
        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("b")))

        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.VoiceNotHereYet, ChatStore.Label.VoiceNotPlayable), labels)
        assertNull(store.state.playback)
        assertTrue(player.started.isEmpty())
    }

    @Test
    fun aNoteThatLeavesTheListStopsAndItsFileGoes() {
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 2))
        voiceBytes[MessageKey("v")] = byteArrayOf(9)
        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("v")))

        messages.value = emptyList()

        assertNull(store.state.playback)
        assertFalse(player.isPlaying())
        assertEquals(listOf("draft-0"), voiceDrafts.deleted)
    }

    @Test
    fun partsThatComeWhileANotePlaysAreDecodedAheadAndPlayOnAtTheSamePlaceWithoutLettingGoOfTheAudio() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        player.length = 2_000
        messages.value = listOf(voiceMessage("v", partsHere = 1, parts = 3))
        store.accept(ChatStore.Intent.ToggleVoice(key))
        assertEquals(listOf("draft-0"), player.started)

        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 3))
        player.length = 3_000
        player.position = 1_000
        tick()

        assertEquals(2, voiceNotes.decoded.size, "decoded as soon as the part came")
        assertEquals(listOf("draft-0"), player.started, "the old file plays on while far from its end")

        player.position = 1_700
        tick()

        assertEquals(listOf("draft-0", "draft-1"), player.started, "moved before the end of the old file")
        assertEquals(1_700, player.from, "at the same place")
        assertEquals(0, player.lettings, "no stop or pause between the files")
        assertEquals(listOf("draft-0"), voiceDrafts.deleted, "the old file goes once the player is off it")
        assertEquals(ChatStore.Playback(key, 1_700, playing = true), store.state.playback)

        tick()
        assertEquals(2, voiceNotes.decoded.size, "nothing new came: no second decode")
    }

    @Test
    fun aPartThatCameAsTheNotePlayedOutPlaysOnFromTheEndWithoutAStop() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        player.length = 2_000
        messages.value = listOf(voiceMessage("v", partsHere = 1, parts = 3))
        store.accept(ChatStore.Intent.ToggleVoice(key))

        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 3))
        player.finish()
        tick()

        assertEquals(listOf("draft-0", "draft-1"), player.started)
        assertEquals(2_000, player.from)
        assertEquals(0, player.lettings)
        assertEquals(listOf("draft-0"), voiceDrafts.deleted)
    }

    @Test
    fun aFileDecodedAheadGoesWhenTheNoteStops() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        player.length = 2_000
        messages.value = listOf(voiceMessage("v", partsHere = 1, parts = 3))
        store.accept(ChatStore.Intent.ToggleVoice(key))
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 3))
        tick()

        messages.value = emptyList()

        assertNull(store.state.playback)
        assertEquals(setOf("draft-0", "draft-1"), voiceDrafts.deleted.toSet())
    }

    @Test
    fun theMoveToNewPartsStartsWhereTheNoteIsOnceTheirDecodeEnds() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        player.length = 2_000
        messages.value = listOf(voiceMessage("v", partsHere = 1, parts = 3))
        store.accept(ChatStore.Intent.ToggleVoice(key))

        val gate = CompletableDeferred<Unit>()
        voiceNotes.decodeGate = gate
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 3))
        player.length = 3_000
        player.position = 1_700
        tick()
        player.position = 1_900
        gate.complete(Unit)

        assertEquals(listOf("draft-0", "draft-1"), player.started)
        assertEquals(1_900, player.from, "the note played on during the decode")
    }

    @Test
    fun aNoteThatPlaysOutDuringTheDecodeGoesOnFromTheEndOfWhatWasHere() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        player.length = 2_000
        messages.value = listOf(voiceMessage("v", partsHere = 1, parts = 3))
        store.accept(ChatStore.Intent.ToggleVoice(key))

        val gate = CompletableDeferred<Unit>()
        voiceNotes.decodeGate = gate
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 3))
        player.position = 1_700
        tick()
        // Played out: a stopped player tells no useful position.
        player.playing = null
        player.position = 0
        gate.complete(Unit)

        assertEquals(listOf("draft-0", "draft-1"), player.started)
        assertEquals(2_000, player.from)
    }

    @Test
    fun aFileDecodedAheadThatMorePartsOvertookGoes() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        player.length = 2_000
        messages.value = listOf(voiceMessage("v", partsHere = 1, parts = 3))
        store.accept(ChatStore.Intent.ToggleVoice(key))
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 3))
        tick()

        messages.value = listOf(voiceMessage("v", partsHere = 3, parts = 3))
        player.finish()
        tick()

        assertEquals(listOf("draft-0", "draft-2"), player.started)
        assertEquals(setOf("draft-0", "draft-1"), voiceDrafts.deleted.toSet(), "the two-part file never played and goes")
    }

    @Test
    fun theCircleShowsPauseAsSoonAsItIsTappedAndBeforeTheDecodeEnds() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 2))
        val gate = CompletableDeferred<Unit>()
        voiceNotes.decodeGate = gate

        store.accept(ChatStore.Intent.ToggleVoice(key))

        assertEquals(ChatStore.Playback(key, 0, playing = true), store.state.playback)
        assertTrue(player.started.isEmpty(), "still decoding")
        gate.complete(Unit)
        assertEquals(listOf("draft-0"), player.started)
    }

    @Test
    fun aTapThatCannotPlayTakesThePauseBack() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        voiceNotes.decodes = false
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 2))
        val labels = labelsOf(store)

        store.accept(ChatStore.Intent.ToggleVoice(key))

        assertNull(store.state.playback)
        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.VoiceNotPlayable), labels)
    }

    @Test
    fun aLongNoteStartsOnItsFirstSecondsAndMovesToTheWholeNoteAtTheSamePlace() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        messages.value = listOf(voiceMessage("v", partsHere = 4, parts = 4, seconds = 60))
        player.length = 3_000

        store.accept(ChatStore.Intent.ToggleVoice(key))

        assertEquals(listOf("draft-0"), player.started)
        assertEquals(listOf<Long?>(3_000), voiceNotes.decodedFirst, "only the first 3 s before the start")

        player.length = 60_000
        player.position = 1_000
        tick()
        assertEquals(listOf<Long?>(3_000, null), voiceNotes.decodedFirst, "the whole note while the start plays")
        assertEquals(listOf("draft-0"), player.started, "the first file plays on while far from its end")

        player.position = 2_700
        tick()
        assertEquals(listOf("draft-0", "draft-1"), player.started)
        assertEquals(2_700, player.from, "at the same place")
        assertEquals(0, player.lettings, "no stop or pause between the files")
        assertEquals(listOf("draft-0"), voiceDrafts.deleted, "the first file goes once the player is off it")

        tick()
        assertEquals(2, voiceNotes.decoded.size, "the whole note decodes once")
    }

    @Test
    fun aLongNoteWhoseStartPlayedOutBeforeTheWholeDecodeGoesOnFromTheEndOfTheStart() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        messages.value = listOf(voiceMessage("v", partsHere = 4, parts = 4, seconds = 60))
        player.length = 3_000
        store.accept(ChatStore.Intent.ToggleVoice(key))

        val gate = CompletableDeferred<Unit>()
        voiceNotes.decodeGate = gate
        player.position = 1_000
        tick()
        player.playing = null
        player.position = 0
        player.length = 60_000
        gate.complete(Unit)

        assertEquals(listOf("draft-0", "draft-1"), player.started)
        assertEquals(3_000, player.from)
    }

    @Test
    fun aShortNoteIsDecodedWholeAtOnce() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 2, seconds = 6))

        store.accept(ChatStore.Intent.ToggleVoice(key))

        assertEquals(listOf<Long?>(null), voiceNotes.decodedFirst)
    }

    @Test
    fun aNotePlayedAgainWhileTheChatIsOpenStartsFromItsKeptFileWithoutADecode() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 2))
        store.accept(ChatStore.Intent.ToggleVoice(key))
        player.finish()
        tick()
        assertNull(store.state.playback, "played out")
        assertTrue(voiceDrafts.deleted.isEmpty(), "its file stays while the chat is open")

        store.accept(ChatStore.Intent.ToggleVoice(key))

        assertEquals(1, voiceNotes.decoded.size, "no second decode")
        assertEquals(listOf("draft-0", "draft-0"), player.started)
        assertEquals(0, player.from)
    }

    @Test
    fun anotherNoteThatPlaysKeepsTheFirstNotesFileAndClosingTheChatDeletesBoth() {
        voiceBytes[MessageKey("a")] = byteArrayOf(9)
        voiceBytes[MessageKey("b")] = byteArrayOf(8)
        messages.value = listOf(voiceMessage("a", partsHere = 2, parts = 2), voiceMessage("b", partsHere = 2, parts = 2))
        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("a")))
        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("b")))
        assertEquals(listOf("draft-0", "draft-1"), player.started)
        assertTrue(voiceDrafts.deleted.isEmpty())

        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("a")))
        assertEquals(listOf("draft-0", "draft-1", "draft-0"), player.started, "a's kept file")
        assertEquals(2, voiceNotes.decoded.size)

        store.dispose()
        assertEquals(setOf("draft-0", "draft-1"), voiceDrafts.deleted.toSet(), "the chat closed")
        assertFalse(player.isPlaying())
        store = storeFor(ChatId(1))
    }

    @Test
    fun aNoteTappedWhileAnotherPlaysSilencesItAndAPauseBeforeItsDecodeKeepsItsOwnPlace() {
        voiceBytes[MessageKey("a")] = byteArrayOf(9)
        voiceBytes[MessageKey("b")] = byteArrayOf(8)
        messages.value = listOf(voiceMessage("a", partsHere = 2, parts = 2), voiceMessage("b", partsHere = 2, parts = 2))
        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("a")))
        player.position = 2_000
        voiceNotes.decodeGate = CompletableDeferred()

        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("b")))

        assertFalse(player.isPlaying(), "a is silent from the tap on b")
        assertEquals(ChatStore.Playback(MessageKey("b"), 0, playing = true), store.state.playback)

        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("b")))

        assertEquals(ChatStore.Playback(MessageKey("b"), 0, playing = false), store.state.playback, "not a's place")

        voiceNotes.decodeGate = null
        store.accept(ChatStore.Intent.ToggleVoice(MessageKey("b")))

        assertEquals(0, player.from, "b starts from its own start")
        assertEquals(ChatStore.Playback(MessageKey("b"), 0, playing = true), store.state.playback)
        assertEquals(listOf(byteArrayOf(9).toList(), byteArrayOf(8).toList()), voiceNotes.decoded.map { it.toList() })
    }

    @Test
    fun onlyTheLastThreeNotesPlayedKeepTheirFiles() {
        val keys = listOf("a", "b", "c", "d")
        keys.forEachIndexed { i, k -> voiceBytes[MessageKey(k)] = byteArrayOf(i.toByte()) }
        messages.value = keys.map { voiceMessage(it, partsHere = 2, parts = 2) }
        fun play(key: String) = store.accept(ChatStore.Intent.ToggleVoice(MessageKey(key)))

        play("a")
        play("b")
        play("c")
        play("a")
        assertEquals(3, voiceNotes.decoded.size, "a played again from its kept file")
        assertTrue(voiceDrafts.deleted.isEmpty())

        play("d")

        assertEquals(listOf("draft-1"), voiceDrafts.deleted, "b, played longest ago, lets go of its file")
        play("b")
        assertEquals(5, voiceNotes.decoded.size, "b is decoded again")
        assertEquals(listOf("draft-1", "draft-2"), voiceDrafts.deleted, "then c is the oldest of the last three")

        store.dispose()
        assertEquals(setOf("draft-0", "draft-1", "draft-2", "draft-3", "draft-4"), voiceDrafts.deleted.toSet())
        store = storeFor(ChatId(1))
    }

    @Test
    fun aNotePausedOnItsFirstSecondsPlaysOnFromThatFile() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        messages.value = listOf(voiceMessage("v", partsHere = 4, parts = 4, seconds = 60))
        player.length = 3_000
        store.accept(ChatStore.Intent.ToggleVoice(key))
        player.position = 1_200
        store.accept(ChatStore.Intent.ToggleVoice(key))

        store.accept(ChatStore.Intent.ToggleVoice(key))

        assertEquals(listOf("draft-0", "draft-0"), player.started)
        assertEquals(1_200, player.from)
        assertEquals(1, voiceNotes.decoded.size)
    }

    @Test
    fun aDecodeCutShortByAPauseLeavesNoFile() {
        val key = MessageKey("v")
        voiceBytes[key] = byteArrayOf(9)
        player.length = 2_000
        messages.value = listOf(voiceMessage("v", partsHere = 1, parts = 3))
        store.accept(ChatStore.Intent.ToggleVoice(key))
        voiceNotes.decodeGate = CompletableDeferred()
        messages.value = listOf(voiceMessage("v", partsHere = 2, parts = 3))
        tick()

        store.accept(ChatStore.Intent.ToggleVoice(key))

        assertEquals(listOf("draft-1"), voiceDrafts.deleted, "the file being written goes with the cancelled decode")
        assertFalse(store.state.playback!!.playing)
    }

    /** One step of the player's clock. */
    private fun tick() {
        main.scheduler.advanceTimeBy(200)
        main.scheduler.runCurrent()
    }

    private fun voiceMessage(
        key: String,
        partsHere: Int,
        parts: Int,
        state: VoiceState = VoiceState.Receiving,
        seconds: Int = 4,
    ) = ChatMessage(
        MessageKey(key), "", mine = false, status = null, at = NOW,
        voice = MessageVoice(seconds.seconds, listOf(0, 128, 255), if (partsHere == parts) VoiceState.Complete else state, partsHere, parts),
    )

    private fun labelsOf(store: ChatStore): List<ChatStore.Label> {
        val labels = mutableListOf<ChatStore.Label>()
        store.labels.onEach { labels += it }.launchIn(TestScope(UnconfinedTestDispatcher()))
        return labels
    }

    @Test
    fun aChangeThePhoneCannotStoreSaysNotSavedAndTheChatStaysAsItIs() {
        messages.value = listOf(message("a", "hi"), message("b", "yo"))
        val labels = labelsOf(store)
        full = true
        history.onClear = { room() }

        store.accept(ChatStore.Intent.SetMuted(true))
        store.accept(ChatStore.Intent.ToggleReaction(MessageKey("a"), "x"))
        store.accept(ChatStore.Intent.Delete(listOf(MessageKey("a")), forEveryone = false))
        store.accept(ChatStore.Intent.ClearHistory)

        assertEquals(List<ChatStore.Label>(4) { ChatStore.Label.NotSaved }, labels)
        assertEquals(2, store.state.messages.size)

        full = false
        store.accept(ChatStore.Intent.SetMuted(true))
        assertEquals(1, mutedAsked.size, "the next try goes")
        assertEquals(4, labels.size)
    }

    /** Nobody asked for these by hand. */
    @Test
    fun openingTypingAndReadMarksThatCannotBeStoredAreSilentAndGoOnLater() {
        store.dispose()
        full = true
        store = storeFor(ChatId(2))
        val labels = labelsOf(store)
        messages.value = listOf(ChatMessage(MessageKey("p"), "hi", mine = false, status = null, at = NOW))
        history.onMark = {
            readAsked++
            room()
        }
        placeAndShow("p")
        store.accept(ChatStore.Intent.Visible(true))
        store.type("h")
        assertEquals(emptyList(), labels)
        assertEquals(1, readAsked)
        assertEquals("h", store.state.text)

        full = false
        store.type("he")
        assertEquals(listOf(true), typingSent, "typing is told again after a failure")
        store.accept(ChatStore.Intent.Visible(true))
        assertEquals(listOf(MessageKey("p")), history.marks)
    }

    @Test
    fun aPrivateChatThatCannotBeStoredIsNotOpened() {
        val labels = labelsOf(store)
        full = true

        store.accept(ChatStore.Intent.MessagePrivately(PeerId(5)))

        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.NoPrivateChat), labels)
    }

    @Test
    fun aMessageThatCannotBeQueuedAgainSaysSoAndCanBeTriedAgain() {
        messages.value = listOf(
            ChatMessage(MessageKey("failed"), "a", mine = true, status = DeliveryStatus.Failed, at = NOW),
            ChatMessage(MessageKey("live"), "b", mine = true, status = null, at = NOW, notSent = true),
        )
        val labels = labelsOf(store)
        full = true
        for (key in listOf("failed", "live")) store.accept(ChatStore.Intent.SendAgain(MessageKey(key)))
        assertEquals(List<ChatStore.Label>(2) { ChatStore.Label.NotQueuedAgain }, labels)

        full = false
        for (key in listOf("failed", "live")) store.accept(ChatStore.Intent.SendAgain(MessageKey(key)))
        assertEquals(4, againAsked, "no tap waits for the failed one")
        assertEquals(2, labels.size)
    }

    @Test
    fun aNoteThatCannotBeStoredSaysSo() {
        val labels = labelsOf(store)
        full = true

        store.accept(ChatStore.Intent.SendVoice("draft-x"))

        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.VoiceSendRefused), labels)
    }

    private fun composer() = store.state.toModel(TimeZone.UTC, NOW).composer

    private val a = MessageKey("a")

    /** "lunch?" and "at noon" are yours, and "a" is edited over the draft "see you", a reply to "b". */
    private fun editA() {
        messages.value = listOf(message("a", "lunch?"), message("b", "at noon"))
        store.type("see you")
        store.accept(ChatStore.Intent.StartReply(MessageKey("b")))
        typingSent.clear()
        store.accept(ChatStore.Intent.StartEdit(a))
    }

    private fun assertDraftIsBack() {
        assertNull(composer().editing)
        assertEquals("see you", composer().text)
        assertEquals(MessageKey("b"), composer().reply?.key)
    }

    @Test
    fun anEditTakesTheComposerAndGivesTheDraftBack() {
        editA()

        assertEquals(ChatComponent.Editing(a, ChatComponent.Body.Text("lunch?")), composer().editing)
        assertEquals("lunch?", composer().text)
        assertNull(composer().reply)
        assertEquals(ChatComponent.Voice.None, composer().voice)

        store.type("lunch at one?")
        assertEquals(ChatComponent.Body.Text("lunch?"), composer().editing?.before, "the strip has what the chat still says")
        store.accept(ChatStore.Intent.CancelEdit)

        assertDraftIsBack()
        assertEquals(emptyList(), edits)
        assertEquals(listOf(false), typingSent, "nobody is told of an edit")
    }

    @Test
    fun theTextOfAnEditIsNeverADraft() {
        editA()
        store.type("lunch at one?")
        main.scheduler.advanceTimeBy(1_000)
        assertEquals("see you", draftOf(ChatId(1)))

        store.accept(ChatStore.Intent.Visible(false))
        store.dispose()
        assertFalse(stored.writes.any { it.orEmpty().startsWith("lunch") }, "${stored.writes}")

        store = storeFor(ChatId(1))
        assertDraftIsBack()
    }

    @Test
    fun theCheckMarkStoresTheTextAndEndsTheEdit() {
        editA()
        store.type("  lunch at one? ")
        store.accept(ChatStore.Intent.Send)

        assertEquals(listOf(a to "lunch at one?"), edits)
        assertDraftIsBack()
        assertEquals(emptyList(), sent)
        val item = store.state.toModel(TimeZone.UTC, NOW).items.filterIsInstance<ChatComponent.Item.Message>().first()
        assertEquals(ChatComponent.Body.Text("lunch at one?"), item.body)
        assertTrue(item.edited)
    }

    @Test
    fun anUnchangedTextOnlyEndsTheEditAndAnEmptyOneCannotBeStored() {
        editA()
        for (none in listOf("", "  \n")) {
            store.type(none)
            assertFalse(composer().canSend)
            store.accept(ChatStore.Intent.Send)
            assertEquals(none, composer().text)
        }

        store.type("lunch? ")
        assertTrue(composer().canSend)
        store.accept(ChatStore.Intent.Send)

        assertDraftIsBack()
        assertEquals(emptyList(), edits)
    }

    @Test
    fun aRefusedEditSaysWhyAndKeepsTheText() {
        val labels = labelsOf(store)
        editA()
        store.type("lunch at one?")

        editResult = EditResult.NotAllowed
        store.accept(ChatStore.Intent.Send)
        editResult = EditResult.Invalid
        store.accept(ChatStore.Intent.Send)
        full = true
        store.accept(ChatStore.Intent.Send)
        full = false

        assertEquals(listOf(ChatStore.Label.EditRefused, ChatStore.Label.NotSaved, ChatStore.Label.NotSaved), labels)
        assertEquals("lunch at one?", composer().text)
        assertTrue(composer().canSend)

        editResult = EditResult.Done
        store.accept(ChatStore.Intent.Send)
        assertDraftIsBack()
    }

    @Test
    fun anEditOfAMessageThatIsGoneEnds() {
        val labels = labelsOf(store)
        editA()
        store.type("lunch at one?")
        editResult = EditResult.Gone
        store.accept(ChatStore.Intent.Send)
        assertDraftIsBack()
        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.MessageGone), labels)

        // The clean-up, or the peer's Delete for everyone.
        store.accept(ChatStore.Intent.StartEdit(a))
        messages.value = messages.value.drop(1)
        assertDraftIsBack()
        assertEquals(2, labels.size)
    }

    @Test
    fun aWipeEndsTheEdit() {
        editA()
        messages.value = emptyList()
        assertNull(composer().editing)
    }

    @Test
    fun deletingTheMessageOrClearingTheChatEndsTheEditWithoutANotice() {
        val labels = labelsOf(store)
        editA()
        store.accept(ChatStore.Intent.Delete(listOf(a), forEveryone = false))
        assertDraftIsBack()

        store.accept(ChatStore.Intent.StartEdit(a))
        store.accept(ChatStore.Intent.ClearHistory)
        assertNull(composer().editing)
        assertEquals(emptyList(), labels)
    }

    @Test
    fun leavingTheChatRightAfterTheCheckMarkStoresTheEdit() {
        editGate = CompletableDeferred()
        editA()
        store.type("lunch at one?")
        store.accept(ChatStore.Intent.Send)
        assertFalse(composer().canSend, "stored once")
        store.accept(ChatStore.Intent.Send)
        store.dispose()

        editGate!!.complete(Unit)

        assertEquals(1, edits.size)
        assertEquals("lunch at one?", messages.value.first().text)
    }

    @Test
    fun whatIsTypedWhileTheEditIsStoredStays() {
        editGate = CompletableDeferred()
        editA()
        store.type("lunch at one?")
        store.accept(ChatStore.Intent.Send)
        store.type("lunch at one? Yes")
        editGate!!.complete(Unit)

        assertEquals("lunch at one? Yes", composer().text)
        assertEquals(ChatComponent.Body.Text("lunch at one?"), composer().editing?.before)
        assertTrue(composer().canSend)
    }

    /** The first one's answer comes late: it does not end the second edit. */
    @Test
    fun theAnswerOfAnEditThatWasLeftTouchesNoOther() {
        editGate = CompletableDeferred()
        editA()
        store.type("lunch at one?")
        store.accept(ChatStore.Intent.Send)
        store.accept(ChatStore.Intent.CancelEdit)
        store.accept(ChatStore.Intent.StartEdit(MessageKey("b")))
        editGate!!.complete(Unit)

        assertEquals(MessageKey("b"), composer().editing?.key)
    }

    @Test
    fun anEditLeavesTheSelectionAndTheSearchAndAReplyLeavesTheEdit() {
        messages.value = listOf(message("a", "lunch?"), message("b", "at noon"))
        store.accept(ChatStore.Intent.OpenSearch)
        store.accept(ChatStore.Intent.ToggleSelection(a))
        store.accept(ChatStore.Intent.StartEdit(a))
        assertNull(store.state.search)
        assertEquals(emptySet(), store.state.selection)

        store.type("lunch at one?")
        store.accept(ChatStore.Intent.StartEdit(a))
        assertEquals("lunch at one?", composer().text, "Edit of the same message again")

        store.accept(ChatStore.Intent.StartReply(MessageKey("b")))
        assertNull(composer().editing)
        assertEquals(MessageKey("b"), composer().reply?.key)
        assertEquals("", composer().text)
    }

    @Test
    fun theLiveAreaEditsNothing() {
        store.dispose()
        kind = ChatKind.Live
        store = storeFor(ChatId(2))
        messages.value = listOf(message("a", "lunch?"))
        store.accept(ChatStore.Intent.StartEdit(a))
        assertNull(composer().editing)
    }

    @Test
    fun editIsOfferedForExactlyOneSelectedMessageThatCanBeEdited() {
        messages.value = listOf(
            message("a", "lunch?"), message("b", "at noon"),
            message("old", "hi").copy(at = NOW - ChatMessage.EDIT_TIME - 1.seconds),
            message("peer", "hello").copy(mine = false, status = null),
        )
        fun offered(vararg keys: String): Boolean {
            keys.forEach { store.accept(ChatStore.Intent.ToggleSelection(MessageKey(it))) }
            val actions = store.state.toModel(TimeZone.UTC, NOW).selection!!.actions
            store.accept(ChatStore.Intent.ClearSelection)
            return ChatComponent.SelectionAction.Edit in actions
        }
        assertTrue(offered("a"))
        assertFalse(offered("a", "b"))
        assertFalse(offered("old"))
        assertFalse(offered("peer"))
    }

    @Test
    fun aPhotoThatJoinsTheAlbumOnTheScreenIsReadToo() {
        fun photo(key: String) = ChatMessage(
            MessageKey(key), "", mine = false, status = null, at = NOW,
            photo = MessagePhoto(4, 3, "blur", PhotoState.Complete, partsHere = 1, parts = 1, PhotoAlbum("x", 0, count = 2)),
        )
        messages.value = listOf(photo("a"))
        store.accept(ChatStore.Intent.Visible(true))
        placeAndShow("a")
        messages.value = listOf(photo("a"), photo("b"))

        assertEquals(listOf("a", "b"), history.marks.map { it.value }, "the row on the screen is the same one")
    }

    /** The message left the window and the phone looks for it; meanwhile the user leaves the edit. */
    @Test
    fun leavingTheEditWhileItsMessageIsLookedForSaysNothing() {
        val labels = labelsOf(store)
        val gate = CompletableDeferred<Unit>()
        editA()
        history.onMessages = { gate.await() }
        messages.value = messages.value.drop(1)
        store.accept(ChatStore.Intent.CancelEdit)

        gate.complete(Unit)

        assertDraftIsBack()
        assertEquals(emptyList(), labels)
    }

    @Test
    fun aSaveThatFailsAfterTheEditWasLeftStillSaysSo() {
        val labels = labelsOf(store)
        for ((result, label) in listOf(EditResult.NotAllowed to ChatStore.Label.EditRefused, EditResult.Invalid to ChatStore.Label.NotSaved)) {
            editGate = CompletableDeferred()
            editResult = result
            editA()
            store.type("lunch at one?")
            store.accept(ChatStore.Intent.Send)
            store.accept(ChatStore.Intent.CancelEdit)
            assertDraftIsBack()

            editGate!!.complete(Unit)
            assertEquals(label, labels.last())
            assertDraftIsBack()
        }
        assertEquals(2, labels.size)
    }

    @Test
    fun theSameMessageEditedAgainDoesNotTakeTheAnswerOfTheFirstSave() {
        val labels = labelsOf(store)
        val first = CompletableDeferred<Unit>()
        editGate = first
        editA()
        store.type("lunch at one?")
        store.accept(ChatStore.Intent.Send)
        store.accept(ChatStore.Intent.CancelEdit)
        store.accept(ChatStore.Intent.StartEdit(a))
        store.type("lunch at two?")
        val second = CompletableDeferred<Unit>()
        editGate = second
        store.accept(ChatStore.Intent.Send)

        first.complete(Unit)
        assertEquals("lunch at two?", composer().text, "the second save is still out")
        assertFalse(composer().canSend)

        second.complete(Unit)
        assertDraftIsBack()
        assertEquals("lunch at two?", messages.value.first().text)
        assertEquals(emptyList(), labels)
    }

    /** Typed in the frame before the check mark or the cross, and delivered after it; and the same into an edit. */
    @Test
    fun aLateKeyOfTheOtherTextIsDropped() {
        editA()
        store.accept(ChatStore.Intent.ChangeText("see you soon", edited = null))
        assertEquals("lunch?", composer().text)

        store.accept(ChatStore.Intent.ChangeText("lunch at one?", edited = a))
        store.accept(ChatStore.Intent.Send)
        store.accept(ChatStore.Intent.ChangeText("lunch at one? Y", edited = a))
        assertDraftIsBack()

        store.accept(ChatStore.Intent.StartEdit(MessageKey("b")))
        store.accept(ChatStore.Intent.ChangeText("lunch at one? Y", edited = a))
        assertEquals("at noon", composer().text)
        store.accept(ChatStore.Intent.CancelEdit)

        main.scheduler.advanceTimeBy(1_000)
        assertEquals("see you", draftOf(ChatId(1)))
        assertFalse(stored.writes.any { it.orEmpty().startsWith("lunch") }, "${stored.writes}")
    }

    @Test
    fun goingToAnEditedMessageThatIsGoneEndsTheEditAndSaysSo() {
        val labels = labelsOf(store)
        editA()
        history.goneInMove = a
        store.accept(ChatStore.Intent.ShowEdited)

        assertDraftIsBack()
        assertEquals(listOf<ChatStore.Label>(ChatStore.Label.MessageGone), labels)
    }
}

/** Into the text that the composer has now. */
private fun ChatStore.type(text: String) = accept(ChatStore.Intent.ChangeText(text, state.editing?.key))
