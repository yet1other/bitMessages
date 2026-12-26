package com.yet1other.bit.feature.chat.sheet.forward

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.MessagePhoto
import com.yet1other.bit.domain.chat.PhotoAlbum
import com.yet1other.bit.domain.chat.PhotoState
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.photo.Photo
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.saved.SavedSummary
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.TestHistory
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent.Output
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent.TargetKind
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent.TargetReach
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ForwardComponentTest {

    private val at = Instant.parse("2026-12-15T20:00:00Z")
    private val source = ChatId(1)
    private val savedId = ChatId(9)
    private val nino = ChatId(11)
    private val levan = ChatId(13)
    private val gone = ChatId(12)
    private val live = ChatId(14)

    private val messages = MutableStateFlow(
        listOf(
            ChatMessage(MessageKey("a"), "Are you at the gate?", mine = false, status = null, at = at),
            ChatMessage(MessageKey("b"), "On my way", mine = true, status = null, at = at),
            ChatMessage(MessageKey("c"), "Battery at 40%", mine = false, status = null, at = at),
        ),
    )
    private val summaries = MutableStateFlow(
        listOf(
            ChatSummary(gone, "Mariam", nearby = true, lastMessage = null, lastActivity = at),
            ChatSummary(nino, "Nino", nearby = true, lastMessage = null, lastActivity = at),
            ChatSummary(levan, "Levan", nearby = false, lastMessage = null, lastActivity = at),
        ),
    )
    private val sent = mutableListOf<Pair<ChatId, String>>()
    private val savedItems = mutableListOf<SavedItem>()

    private var unreadable = emptySet<MessageKey>()

    /** Saving waits for this, or throws. */
    private var hold: CompletableDeferred<Unit>? = null
    private var broken = false

    private val chats = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = summaries
        override fun chat(id: ChatId): Flow<ChatHeader?> = MutableStateFlow(
            if (id == live) ChatHeader(id, ChatKind.Live, nearby = false, inArea = 3) else ChatHeader(id, ChatKind.Private("3F2A"), nearby = true),
        )
        override suspend fun sendText(chat: ChatId, text: String, replyTo: MessageKey?): SendResult {
            sent += chat to text
            return if (chat == gone) SendResult.NoSuchChat else SendResult.Committed
        }
        override suspend fun photoContent(chat: ChatId, key: MessageKey): ByteArray? =
            if (key in unreadable) null else byteArrayOf(key.value.last().code.toByte())
        override suspend fun sendPhotos(chat: ChatId, photos: List<Photo>, caption: String, replyTo: MessageKey?): SendResult {
            sent += chat to "${photos.map { it.jpeg.single().toInt().toChar() }} $caption"
            return if (chat == gone) SendResult.NoSuchChat else SendResult.Committed
        }
        override suspend fun setReactions(chat: ChatId, key: MessageKey, emoji: List<String>) = SetReactionsResult.Committed
        override suspend fun setTyping(chat: ChatId, typing: Boolean) = Unit
        override suspend fun setPinned(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setArchived(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun setMuted(chats: Set<ChatId>, on: Boolean) = Unit
        override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails? = null
        override suspend fun deleteMessages(chat: ChatId, keys: List<MessageKey>, forEveryone: Boolean) = DeleteMessagesResult.Committed(0)
    }
    private var noSavedChat = false
    private val saved = object : SavedMessagesRepository {
        override suspend fun chat(): ChatId = savedId
        override val summary: Flow<SavedSummary> = flow {
            if (noSavedChat) throw NotStoredException(IllegalStateException())
            emit(SavedSummary(savedId, lastText = null, lastActivity = at))
        }
        override suspend fun save(items: List<SavedItem>): Boolean {
            savedItems += items
            hold?.await()
            if (broken) throw NotStoredException(IllegalStateException())
            return items.none { it.text.isBlank() }
        }
        override val eraseOnWipe: Flow<Boolean> = MutableStateFlow(true)
        override suspend fun setEraseOnWipe(erase: Boolean) = Unit
    }
    private val lifecycle = LifecycleRegistry()
    private val outputs = mutableListOf<Output>()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() {
        lifecycle.destroy()
        Dispatchers.resetMain()
    }

    private fun forward(keys: List<String>, from: ChatId = source): ForwardComponent {
        lifecycle.resume()
        val sender = ForwardSender(chats, saved, AppDispatchers(default = Dispatchers.Unconfined))
        return DefaultForwardComponentFactory(chats, TestHistory { messages }, saved, sender)(
            DefaultComponentContext(lifecycle), from, keys.map(::MessageKey),
        ) { outputs += it }
    }

    @Test
    fun somebodyBlockedAfterTheyWereTickedGetsNothing() {
        val peer = Peer(
            PeerId(0x62A4_0000_0000_0003), "Nino", Avatar.Shape(0, 0), verified = false, favorite = false, blocked = true, lastSeen = null, known = true,
        )
        val forward = forward(listOf("a"))
        forward.onTargetClicked(nino)
        forward.onTargetClicked(levan)
        summaries.value = summaries.value.map { if (it.id == nino) it.copy(peer = peer) else it }
        assertEquals(listOf(levan), forward.model.value.targets.filter { it.checked }.map { it.chat })

        forward.onSendClicked()
        assertEquals(listOf(levan), sent.map { it.first })
    }

    @Test
    fun savedMessagesComesFirstAndStaysWhateverTheSearch() {
        val forward = forward(listOf("a"))

        val targets = forward.model.value.targets
        assertEquals(listOf(savedId, gone, nino, levan), targets.map { it.chat })
        assertEquals(TargetKind.Saved, targets.first().kind)
        assertEquals(TargetReach.OnThisPhone, targets.first().reach)
        assertEquals(TargetReach.WaitsInOutbox, targets.last().reach, "out of range waits in the Outbox")

        forward.onQueryChanged("lev")
        assertEquals(listOf(savedId, levan), forward.model.value.targets.map { it.chat })
    }

    @Test
    fun aPersonIsFoundByTheNicknameAndTheCodeAndFollowsAChange() {
        val fox = Avatar.Emoji(index = 5, color = 1)
        val peer = Peer(
            PeerId(0x62A4_0000_0000_0003), "Nino", fox, verified = false, favorite = false, blocked = false, lastSeen = null, known = true,
        )
        val named = ChatSummary(nino, "62A4", nearby = true, lastMessage = null, lastActivity = at, peer = peer)
        summaries.value = listOf(named, ChatSummary(levan, "0D44", nearby = false, lastMessage = null, lastActivity = at))
        val forward = forward(listOf("a"))
        fun found(query: String): List<ChatId> {
            forward.onQueryChanged(query)
            return forward.model.value.targets.drop(1).map { it.chat }
        }

        assertEquals(listOf(nino), found("nin"))
        assertEquals(listOf(nino), found("#62a4"))
        assertEquals(listOf(levan), found("0d"))
        assertEquals(emptyList(), found("#"))
        assertEquals(listOf(nino, levan), found(""))
        val (first, second) = forward.model.value.targets.drop(1)
        assertEquals(PeerName("Nino", "62A4") to fox, first.peer to first.avatar)
        assertEquals("N" to "0", first.initials to second.initials)
        assertEquals(PeerName(null, "0D44") to null, second.peer to second.avatar)

        summaries.value = listOf(named.copy(peer = peer.copy(blocked = true)))
        assertEquals(emptyList(), found(""), "nothing goes to somebody who is blocked")

        summaries.value = listOf(named.copy(peer = peer.copy(nickname = "Nina")))
        assertEquals(PeerName("Nina", "62A4"), forward.model.value.targets.last().peer)
    }

    @Test
    fun forwardingFromSavedMessagesDoesNotOfferItAgain() {
        val forward = forward(listOf("a"), from = savedId)

        assertFalse(forward.model.value.targets.any { it.chat == savedId })
    }

    @Test
    fun severalMessagesGoInListOrderToEachChat() {
        val forward = forward(listOf("c", "a"))
        assertEquals(2, forward.model.value.count)
        assertEquals(ChatComponent.Body.Text("Are you at the gate?"), forward.model.value.body)

        forward.onTargetClicked(levan)
        forward.onTargetClicked(nino)
        forward.onTargetClicked(savedId)
        forward.onSendClicked()

        assertEquals(
            listOf(nino to "Are you at the gate?", nino to "Battery at 40%", levan to "Are you at the gate?", levan to "Battery at 40%"),
            sent,
        )
        assertEquals(listOf(SavedItem("Are you at the gate?", "3F2A"), SavedItem("Battery at 40%", "3F2A")), savedItems)
        assertEquals(ForwardResult(chats = 3, asked = 6, stored = 6, toSavedOnly = false), result())
    }

    @Test
    fun aDoubleTapSendsOnce() {
        val forward = forward(listOf("b"))
        forward.onTargetClicked(nino)

        forward.onSendClicked()
        forward.onSendClicked()

        assertEquals(listOf(nino to "On my way"), sent)
        assertEquals(1, outputs.size)
        assertFalse(forward.model.value.canSend)
    }

    @Test
    fun aMessageDeletedWhileTheSheetIsOpenIsSkipped() {
        val forward = forward(listOf("a", "b"))
        forward.onTargetClicked(nino)

        messages.value = messages.value.filterNot { it.key == MessageKey("a") }
        forward.onSendClicked()

        assertEquals(listOf(nino to "On my way"), sent)
    }

    @Test
    fun aChatThatIsGoneDoesNotStopTheOthers() {
        val forward = forward(listOf("a"))
        forward.onTargetClicked(gone)
        forward.onTargetClicked(nino)

        forward.onSendClicked()

        assertEquals(listOf(gone to "Are you at the gate?", nino to "Are you at the gate?"), sent)
        assertEquals(ForwardResult(chats = 2, asked = 2, stored = 1, toSavedOnly = false), result())
    }

    /** Not offered by the sheet; refused all the same (ADR-044 §12). */
    @Test
    fun nothingIsForwardedIntoTheLiveArea() = runTest {
        val result = ForwardSender(chats, saved, AppDispatchers(default = Dispatchers.Unconfined))
            .send(source, listOf(live, gone), savedChat = savedId) { listOf(ForwardItem.Text(SavedItem("a", from = null))) }
            .await()

        assertEquals(0, result.stored)
        assertEquals(listOf(gone), sent.map { it.first }, "the Live area was never asked")
    }

    @Test
    fun sendingGoesOnAfterTheSheetCloses() {
        val forward = forward(listOf("a"))
        forward.onTargetClicked(savedId)

        hold = CompletableDeferred()
        forward.onSendClicked()
        lifecycle.destroy()
        assertFalse(sentOutput().result.isCompleted, "no result before the text is stored")
        hold?.complete(Unit)

        assertEquals(1, savedItems.size)
        assertEquals(ForwardResult(chats = 1, asked = 1, stored = 1, toSavedOnly = true), result())
        assertTrue(sent.isEmpty())
    }

    @Test
    fun aBlankTextIsCountedAndTheOthersAreSaved() {
        messages.value = messages.value.map { if (it.key == MessageKey("b")) it.copy(text = "  ") else it }
        val forward = forward(listOf("a", "b", "c"))
        forward.onTargetClicked(savedId)

        forward.onSendClicked()

        assertEquals(ForwardResult(chats = 1, asked = 3, stored = 2, toSavedOnly = true), result())
    }

    @Test
    fun aFailedSaveStopsNothingElseAndIsNotCounted() {
        broken = true
        val forward = forward(listOf("a", "c"))
        forward.onTargetClicked(savedId)
        forward.onTargetClicked(nino)

        forward.onSendClicked()

        assertEquals(2, sent.size)
        assertEquals(2, savedItems.size)
        assertEquals(ForwardResult(chats = 2, asked = 4, stored = 2, toSavedOnly = false), result())
    }

    /** The first look at the summary makes the chat. */
    @Test
    fun withNoRoomForTheSavedChatThePeopleCanStillBePicked() {
        noSavedChat = true

        assertEquals(listOf(gone, nino, levan), forward(listOf("a")).model.value.targets.map { it.chat })
    }

    private fun photo(key: String, caption: String = "", side: Int = 1280, album: PhotoAlbum? = PhotoAlbum("x", 0, 2)) = ChatMessage(
        MessageKey(key), caption, mine = false, status = null, at = at,
        photo = MessagePhoto(side, 960, "blur", PhotoState.Complete, 3, 3, album),
    )

    @Test
    fun anAlbumGoesAsOneWithItsCaptionBetweenTheTexts() {
        messages.value = listOf(messages.value.first(), photo("p", "Water point"), photo("q"), photo("r", album = null), messages.value.last())
        val forward = forward(listOf("a", "p", "q", "r", "c"))
        forward.onTargetClicked(nino)
        forward.onTargetClicked(savedId)
        forward.onSendClicked()

        assertEquals(
            listOf(nino to "Are you at the gate?", nino to "[p, q] Water point", nino to "[r] ", nino to "Battery at 40%"),
            sent.filter { it.first == nino },
        )
        assertEquals(listOf("[p, q] Water point", "[r] "), sent.filter { it.first == savedId }.map { it.second })
        assertEquals(ForwardResult(chats = 2, asked = 10, stored = 10, toSavedOnly = false), result())
    }

    @Test
    fun anAlbumGoesInTheOrderItWasChosen() {
        messages.value = listOf(photo("q", album = PhotoAlbum("x", 1, 2)), photo("p", "Camp", album = PhotoAlbum("x", 0, 2)))
        val forward = forward(listOf("q", "p"))
        forward.onTargetClicked(nino)
        forward.onSendClicked()

        assertEquals(listOf(nino to "[p, q] Camp"), sent)
    }

    @Test
    fun aPhotoThatCannotBeReadOrIsTooLargeIsNotCountedAsForwarded() {
        messages.value = listOf(photo("p", "Water point"), photo("q"), photo("r", side = 4000))
        unreadable = setOf(MessageKey("p"))
        val forward = forward(listOf("p", "q", "r"))
        assertEquals(ChatComponent.Body.Photos(emptyList(), "Water point"), forward.model.value.body)
        forward.onTargetClicked(nino)
        forward.onSendClicked()

        assertEquals(listOf(nino to "[q] Water point"), sent)
        assertEquals(ForwardResult(chats = 1, asked = 3, stored = 1, toSavedOnly = false), result())
    }

    @Test
    fun noPhotoIsForwardedIntoTheLiveArea() = runTest {
        val result = ForwardSender(chats, saved, AppDispatchers(default = Dispatchers.Unconfined))
            .send(source, listOf(live), savedChat = savedId) { listOf(ForwardItem.Photos(listOf(photo("p")), "")) }
            .await()

        assertEquals(0 to 1, result.stored to result.asked)
        assertTrue(sent.isEmpty())
    }

    private fun sentOutput(): Output.Sent = assertIs<Output.Sent>(outputs.single())

    private fun result(): ForwardResult = sentOutput().result.getCompleted()
}
