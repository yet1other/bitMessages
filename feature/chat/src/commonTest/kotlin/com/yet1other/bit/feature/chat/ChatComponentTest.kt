package com.yet1other.bit.feature.chat

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.backhandler.BackDispatcher
import com.arkivanov.essenty.instancekeeper.InstanceKeeperDispatcher
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.essenty.statekeeper.StateKeeperDispatcher
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.domain.audio.EncodedVoice
import com.yet1other.bit.domain.chat.ChatEntry
import com.yet1other.bit.domain.chat.ChatHeader
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatNote
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.ChatSummary
import com.yet1other.bit.domain.chat.DeleteMessagesResult
import com.yet1other.bit.domain.chat.DeliveryStatus
import com.yet1other.bit.domain.chat.EditResult
import com.yet1other.bit.domain.chat.FileState
import com.yet1other.bit.domain.chat.HistoryPlace
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageFile
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.MessagePhoto
import com.yet1other.bit.domain.chat.MessageVoice
import com.yet1other.bit.domain.chat.PhotoAlbum
import com.yet1other.bit.domain.chat.PhotoState
import com.yet1other.bit.domain.chat.SendResult
import com.yet1other.bit.domain.chat.SetReactionsResult
import com.yet1other.bit.domain.chat.VoiceState
import com.yet1other.bit.domain.identity.IdentityKeysView
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.outbox.OutboxItem
import com.yet1other.bit.domain.outbox.OutboxRepository
import com.yet1other.bit.domain.outbox.SendAgainResult
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.photo.Photo
import com.yet1other.bit.domain.photo.PhotoLimits
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.saved.SavedSummary
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.block.PreviewBlockPeerComponent
import com.yet1other.bit.feature.chat.dialog.clear.DefaultClearHistoryComponentFactory
import com.yet1other.bit.feature.chat.dialog.delete.DefaultDeleteMessagesComponentFactory
import com.yet1other.bit.feature.chat.dialog.delete.DeleteMessagesComponent
import com.yet1other.bit.feature.chat.files.ChatFiles
import com.yet1other.bit.feature.chat.menu.author.DefaultAuthorMenuComponentFactory
import com.yet1other.bit.feature.chat.menu.chat.ChatMenuComponent
import com.yet1other.bit.feature.chat.menu.chat.DefaultChatMenuComponentFactory
import com.yet1other.bit.feature.chat.menu.link.DefaultLinkMenuComponentFactory
import com.yet1other.bit.feature.chat.menu.link.LinkMenuComponent
import com.yet1other.bit.feature.chat.menu.message.DefaultMessageMenuComponentFactory
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent
import com.yet1other.bit.feature.chat.panel.attach.AttachPanelComponent.Item
import com.yet1other.bit.feature.chat.panel.attach.DefaultAttachPanelComponentFactory
import com.yet1other.bit.feature.chat.panel.emoji.DefaultEmojiPanelComponentFactory
import com.yet1other.bit.feature.chat.photos.PhotosComponent
import com.yet1other.bit.feature.chat.photos.PickedPhoto
import com.yet1other.bit.feature.chat.photos.testPhotos
import com.yet1other.bit.feature.chat.sendfile.FileCopy
import com.yet1other.bit.feature.chat.sendfile.PickedFile
import com.yet1other.bit.feature.chat.sendfile.PreviewSendFileComponent
import com.yet1other.bit.feature.chat.sendfile.SendFileComponent
import com.yet1other.bit.feature.chat.sheet.emoji.DefaultEmojiPickerComponentFactory
import com.yet1other.bit.feature.chat.sheet.emoji.store.EmojiPickerStoreFactory
import com.yet1other.bit.feature.chat.sheet.forward.DefaultForwardComponentFactory
import com.yet1other.bit.feature.chat.sheet.forward.ForwardSender
import com.yet1other.bit.feature.chat.sheet.info.DefaultMessageInfoComponentFactory
import com.yet1other.bit.feature.chat.sheet.info.store.MessageInfoStoreFactory
import com.yet1other.bit.feature.chat.sheet.reactions.DefaultReactionsComponentFactory
import com.yet1other.bit.feature.chat.sheet.reactions.ReactionsComponent
import com.yet1other.bit.feature.chat.sheet.reactions.store.ReactionsStoreFactory
import com.yet1other.bit.feature.chat.sheet.text.DefaultSelectTextComponentFactory
import com.yet1other.bit.feature.chat.sheet.text.SelectTextComponent
import com.yet1other.bit.feature.chat.store.ChatClearer
import com.yet1other.bit.feature.chat.store.ChatDrafts
import com.yet1other.bit.feature.chat.store.ChatEditor
import com.yet1other.bit.feature.chat.store.ChatOpener
import com.yet1other.bit.feature.chat.store.ChatSender
import com.yet1other.bit.feature.chat.store.ChatStoreFactory
import com.yet1other.bit.feature.chat.store.TestAudioPlayer
import com.yet1other.bit.feature.chat.store.testChatVoices
import com.yet1other.bit.feature.chat.viewer.PhotoViewerComponent
import com.yet1other.bit.feature.chat.viewer.PreviewPhotoViewerComponent
import com.yet1other.bit.feature.chat.voice.PreviewVoiceRecorderComponent
import com.yet1other.bit.feature.chat.voice.VoiceRecorderComponent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ChatComponentTest {

    private val at = Instant.parse("2026-11-27T14:03:00Z")
    private val repository = object : ChatRepository {
        override fun chats(): Flow<List<ChatSummary>> = emptyFlow()
        override fun chat(id: ChatId): Flow<ChatHeader?> = headerLate ?: when {
            liveChat -> MutableStateFlow(ChatHeader(id, ChatKind.Live, nearby = false, inArea = 12))
            savedChat -> MutableStateFlow(ChatHeader(id, ChatKind.Saved, nearby = false))
            // Follows setMuted, as the repository's chat flow does.
            else -> privateHeader
        }
        override suspend fun privateChat(peer: PeerId): ChatId? {
            askedPrivate += peer
            return privateChat
        }
        override suspend fun acceptFile(chat: ChatId, key: MessageKey) {
            fileCalls += "accept ${key.value}"
        }
        override suspend fun cancelFile(chat: ChatId, key: MessageKey) {
            fileCalls += "cancel ${key.value}"
        }
        override suspend fun openableFile(chat: ChatId, key: MessageKey): String? {
            fileCalls += "copy ${key.value}"
            return copyPath
        }
        override suspend fun sendPhotos(chat: ChatId, photos: List<Photo>, caption: String, replyTo: MessageKey?): SendResult {
            photosSent += replyTo
            photosGate?.await()
            return SendResult.Committed
        }
        override suspend fun photoContent(chat: ChatId, key: MessageKey): ByteArray? {
            photosRead += key
            if (outboxFails) throw NotStoredException(IllegalStateException())
            return byteArrayOf(7)
        }
        override suspend fun voiceContent(chat: ChatId, key: MessageKey): ByteArray? = byteArrayOf(9).takeIf { voiceIn }
        override suspend fun sendVoice(chat: ChatId, voice: EncodedVoice, replyTo: MessageKey?): SendResult {
            voicesSent += voice to replyTo
            return voiceResult
        }
        override suspend fun sendText(chat: ChatId, text: String, replyTo: com.yet1other.bit.domain.chat.MessageKey?): SendResult {
            textsSent += text
            return sendResult
        }
        override suspend fun sendAgain(chat: ChatId, key: MessageKey): SendResult {
            sentAgain += key
            againGate?.await()
            return againResult
        }
        override suspend fun setReactions(chat: ChatId, key: com.yet1other.bit.domain.chat.MessageKey, emoji: List<String>): SetReactionsResult {
            askedIn += chat
            reacted += key to emoji
            return reactionResult
        }

        override suspend fun setTyping(chat: com.yet1other.bit.domain.chat.ChatId, typing: Boolean) { typingSent += typing }
        override suspend fun setPinned(chats: Set<com.yet1other.bit.domain.chat.ChatId>, on: Boolean) = Unit
        override suspend fun setArchived(chats: Set<com.yet1other.bit.domain.chat.ChatId>, on: Boolean) = Unit
        override suspend fun setMuted(chats: Set<com.yet1other.bit.domain.chat.ChatId>, on: Boolean) {
            mutedAsked += chats to on
            privateHeader.value = privateHeader.value.copy(muted = on)
        }
        override suspend fun messageDetails(chat: ChatId, key: MessageKey): MessageDetails? = null
        override suspend fun editText(chat: ChatId, key: MessageKey, text: String): EditResult {
            edited += key to text
            return editResult
        }
        override suspend fun deleteMessages(chat: ChatId, keys: List<MessageKey>, forEveryone: Boolean): DeleteMessagesResult {
            askedIn += chat
            deleted += keys to forEveryone
            return if (refuseDelete) DeleteMessagesResult.NotOwn else DeleteMessagesResult.Committed(keys.size)
        }
    }

    /** What the chat has, as the repository gives it. */
    private fun entries(): Flow<List<ChatEntry>> = if (!liveChat) messages() else liveLines ?: MutableStateFlow(
        listOfNotNull(
            ChatMessage(MessageKey("a"), "Is the water point open?", mine = false, status = null, at = at, author = alex),
            ChatNote.Joined(MessageKey("j"), at, alex),
            ChatMessage(MessageKey("b"), "Until 20:00", mine = true, status = null, at = at),
            ChatMessage(MessageKey("n"), "Anyone at the gate?", mine = true, status = null, at = at, notSent = true).takeIf { notSent },
        ),
    )

    private fun messages(): Flow<List<ChatMessage>> = MutableStateFlow(
        // As the repository gives them: a note is yours and has no status.
        if (savedChat) listOf(
            ChatMessage(MessageKey("a"), "from the gate", mine = true, status = null, at = at, forwardedFrom = "3F2A"),
            ChatMessage(MessageKey("b"), "a note", mine = true, status = null, at = at),
        ) + listOfNotNull(
            ChatMessage(
                MessageKey("v"), "", mine = true, status = null, at = at,
                voice = MessageVoice(4.seconds, listOf(0, 128, 255), VoiceState.Complete, partsHere = 1, parts = 1),
            ).takeIf { voiceIn },
        ) else listOf(
            ChatMessage(MessageKey("a"), "Are you at the gate?", mine = false, status = null, at = at),
            ChatMessage(
                MessageKey("b"),
                "On my way",
                mine = true,
                status = statusOfB,
                at = at - ageOfB,
                reactions = com.yet1other.bit.domain.chat.MessageReactions(listOf("🔥"), mineOnB, emptySet()),
            ),
        ) + listOfNotNull(
            ChatMessage(
                MessageKey("v"), "", mine = false, status = null, at = at,
                voice = MessageVoice(4.seconds, listOf(0, 128, 255), VoiceState.Complete, partsHere = 2, parts = 2),
            ).takeIf { voiceIn },
        ) + photos,
    )

    /** After the others. */
    private var photos = emptyList<ChatMessage>()
    private val viewed = mutableListOf<Triple<String, Int, Set<String>>>()
    private val photosRead = mutableListOf<MessageKey>()

    private val history = TestHistory { entries() }
    private val identity = object : IdentityRepository {
        override val state = MutableStateFlow<IdentityState>(
            IdentityState.Ready(MyIdentity("Ruslan", IdentityKeysView("fingerprint", colorIndex = 4, qrText = "qr", Avatar.Shape(0, 0)), Avatar.Shape(0, 0))),
        )
        override suspend fun prepare(): IdentityKeysView? = null
        override suspend fun finish(nickname: String, avatar: Avatar?) = true
        override suspend fun rename(nickname: String) = true
        override suspend fun setAvatar(avatar: Avatar) = true
    }
    private val saved = object : SavedMessagesRepository {
        override suspend fun chat(): ChatId = ChatId(9)
        override val summary: Flow<SavedSummary> = MutableStateFlow(SavedSummary(ChatId(9), lastText = null, lastActivity = at))
        override suspend fun save(items: List<SavedItem>): Boolean {
            savedItems += items
            hold?.await()
            return items.none { it.text in refused }
        }
        override val eraseOnWipe: Flow<Boolean> = MutableStateFlow(true)
        override suspend fun setEraseOnWipe(erase: Boolean) = Unit
    }
    private val savedItems = mutableListOf<SavedItem>()

    /** Saving waits for this; the texts in [refused] are not stored. */
    private var hold: CompletableDeferred<Unit>? = null
    private var refused = emptySet<String>()

    private val voicesSent = mutableListOf<Pair<EncodedVoice, MessageKey?>>()
    private var voiceResult: SendResult = SendResult.Committed

    /** The private chat or Saved messages also holds the voice note "v"; a test sets it before [chat]. */
    private var voiceIn = false
    private val player = TestAudioPlayer()

    /** The chat is Saved messages; a test sets it before [chat]. */
    private var savedChat = false

    /** The chat is the Live area; a test sets it before [chat]. */
    private var liveChat = false
    private val alex = Peer(
        PeerId(0x371C_0000_0000_0001), "Alex", Avatar.Shape(0, 0),
        verified = false, favorite = false, blocked = false, lastSeen = null, known = false,
    )
    private var privateChat: ChatId? = ChatId(7)
    private val askedPrivate = mutableListOf<PeerId>()
    private var sendResult: SendResult = SendResult.Committed

    /** Your message "b" of the private chat; a test sets it before [chat]. */
    private var statusOfB = DeliveryStatus.Sent
    private var ageOfB = Duration.ZERO
    private var clock = Instant.parse("2026-11-27T15:00:00Z")
    private var outboxFails = false
    private var queuedAgainResult = SendAgainResult.Queued
    private val queuedAgain = mutableListOf<Pair<ChatId, MessageKey>>()
    private val outbox = object : OutboxRepository {
        override val items: Flow<List<OutboxItem>> = emptyFlow()
        override suspend fun sendAgain(chat: ChatId, key: MessageKey): SendAgainResult {
            queuedAgain += chat to key
            againGate?.await()
            if (outboxFails) throw NotStoredException(IllegalStateException())
            return queuedAgainResult
        }
    }

    /** The Live area has your message "n" that nobody took. */
    private var notSent = false
    private var againResult: SendResult = SendResult.Committed
    private var againGate: CompletableDeferred<Unit>? = null
    private val sentAgain = mutableListOf<MessageKey>()

    /** The header's flow when a test loads it later than the messages. */
    private var headerLate: MutableStateFlow<ChatHeader?>? = null

    /** The lines of the Live area when a test changes them or loads them late. */
    private var liveLines: Flow<List<ChatEntry>>? = null

    /** Your reactions on "b"; a test sets it before [chat]. */
    private var mineOnB = listOf("👍")
    private val reacted = mutableListOf<Pair<MessageKey, List<String>>>()
    private val deleted = mutableListOf<Pair<List<MessageKey>, Boolean>>()
    private val edited = mutableListOf<Pair<MessageKey, String>>()
    private val textsSent = mutableListOf<String>()

    /** What each album replies to. */
    private var photosGate: CompletableDeferred<Unit>? = null
    private val photosSent = mutableListOf<MessageKey?>()
    private var editResult = EditResult.Done
    private var refuseDelete = false

    private var reactionResult: SetReactionsResult = SetReactionsResult.Committed

    /** The chat of every delete and reaction the repository was asked for. */
    private val askedIn = mutableListOf<ChatId>()
    private val typingSent = mutableListOf<Boolean>()
    private val privateHeader = MutableStateFlow(ChatHeader(ChatId(1), ChatKind.Private("3F2A"), nearby = true))
    private val mutedAsked = mutableListOf<Pair<Set<ChatId>, Boolean>>()
    private val back = BackDispatcher()
    private val fileCalls = mutableListOf<String>()
    private var copyPath: String? = "/cache/trail-map.pdf"
    private val pickedFiles = mutableListOf<Pair<PickedFile, MessageKey?>>()

    private val main = UnconfinedTestDispatcher()
    private val lifecycle = LifecycleRegistry()
    private val outputs = mutableListOf<ChatComponent.Output>()

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(main)
    }

    @AfterTest
    fun tearDown() {
        lifecycle.destroy()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    /** What the open recorder hands to the chat. */
    private var recorderOutput: ((VoiceRecorderComponent.Output) -> Unit)? = null
    private val recorderHandsFree = mutableListOf<Boolean>()

    private fun chat(
        context: ComponentContext = DefaultComponentContext(lifecycle, backHandler = back),
        drafts: ChatDrafts = testChatDrafts(),
    ): ChatComponent {
        val storeFactory = DefaultStoreFactory()
        val wallClock = WallClock { clock.toEpochMilliseconds() }
        lifecycle.resume()
        return DefaultChatComponentFactory(
            storeFactory = ChatStoreFactory(storeFactory, repository, history, drafts, ChatSender(repository, drafts, AppDispatchers()), testChatVoices(repository, player), ChatClearer(history, AppDispatchers()), ChatEditor(repository, AppDispatchers()), ChatOpener(repository, AppDispatchers()), outbox, testChatPlaces(), blocks),
            chats = repository,
            wallClock = wallClock,
            messageMenu = DefaultMessageMenuComponentFactory(),
            chatMenu = DefaultChatMenuComponentFactory(),
            authorMenu = DefaultAuthorMenuComponentFactory(),
            linkMenu = DefaultLinkMenuComponentFactory(),
            selectText = DefaultSelectTextComponentFactory(history),
            messageInfo = DefaultMessageInfoComponentFactory(MessageInfoStoreFactory(storeFactory, repository, history), wallClock),
            emojiPicker = DefaultEmojiPickerComponentFactory(EmojiPickerStoreFactory(storeFactory)),
            emojiPanel = DefaultEmojiPanelComponentFactory(EmojiPickerStoreFactory(storeFactory)),
            attachPanel = DefaultAttachPanelComponentFactory(),
            reactions = DefaultReactionsComponentFactory(ReactionsStoreFactory(storeFactory, repository, history, identity)),
            deleteMessages = DefaultDeleteMessagesComponentFactory(),
            clearHistory = DefaultClearHistoryComponentFactory(),
            forward = DefaultForwardComponentFactory(repository, history, saved, ForwardSender(repository, saved, AppDispatchers(default = Dispatchers.Unconfined))),
            recorder = VoiceRecorderComponent.Factory { _, _, handsFree, onOutput ->
                recorderHandsFree += handsFree
                recorderOutput = onOutput
                PreviewVoiceRecorderComponent(onOutput = onOutput)
            },
            photos = testPhotos(repository),
            viewer = PhotoViewerComponent.Factory { _, _, first, known, uncovered, _, _, onClosed ->
                viewed += Triple(first.value, known.count { it.photo != null }, uncovered.map { it.value }.toSet())
                PreviewPhotoViewerComponent(onClosed = onClosed)
            },
            sendFile = SendFileComponent.Factory { _, _, picked, replyTo, onOutput ->
                pickedFiles += picked to replyTo
                PreviewSendFileComponent(onOutput = onOutput)
            },
            files = ChatFiles(repository, ChatOpener(repository, AppDispatchers()), AppDispatchers(io = Dispatchers.Unconfined)),
            blockPeer = BlockPeerComponent.Factory { context, peer, nickname, onOutput ->
                // As the real one: it stores in its own scope, which ends with the dialog.
                val scope = context.coroutineScope()
                PreviewBlockPeerComponent(PeerName(nickname, peer.code)) { output ->
                    if (output != BlockPeerComponent.Output.Blocked) return@PreviewBlockPeerComponent onOutput(output)
                    scope.launch { onOutput(if (blocks.block(peer)) output else BlockPeerComponent.Output.NotSaved) }
                }
            },
        )(context, ChatId(1)) { outputs += it }
    }

    private val sam = alex.copy(id = PeerId(0x3F2A_0000_0000_0001), nickname = "Sam")
    private val blocks = TestBlocks { id, on ->
        if (id == sam.id) privateHeader.value = privateHeader.value.copy(peer = sam.copy(blocked = on))
    }

    private fun ChatComponent.blockDialog() = (dialogSlot.value.child?.instance as? ChatComponent.Dialog.Block)?.component

    private fun ChatComponent.chatMenu() = assertIs<ChatComponent.Menu.Chat>(menuSlot.value.child?.instance).component

    @Test
    fun blockIsInTheMenuOfAPrivateChatAndUnblockWhileBlocked() {
        privateHeader.value = privateHeader.value.copy(peer = sam)
        val chat = chat()
        chat.onMoreClicked()
        assertEquals(PeerName("Sam", "3F2A"), chat.chatMenu().model.value.peer)

        chat.chatMenu().onItemClicked(ChatMenuComponent.ChatMenuItem.Block)
        assertNotNull(chat.blockDialog()).onBlockClicked()
        assertNull(chat.blockDialog())
        assertTrue(chat.model.value.composer.blocked)

        chat.onMoreClicked()
        assertTrue(ChatMenuComponent.ChatMenuItem.Block !in chat.chatMenu().model.value.items)
        chat.chatMenu().onItemClicked(ChatMenuComponent.ChatMenuItem.Unblock)
        assertFalse(chat.model.value.composer.blocked)

        privateHeader.value = privateHeader.value.copy(peer = null)
        chat.onMoreClicked()
        assertTrue(ChatMenuComponent.ChatMenuItem.Block !in chat.chatMenu().model.value.items, "nobody is known behind the code")
    }

    @Test
    fun theHeaderSaysBlockedBeforeTheBlockReturns() {
        privateHeader.value = privateHeader.value.copy(peer = sam)
        val gate = CompletableDeferred<Unit>()
        blocks.gate = gate
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onMoreClicked()
        chat.chatMenu().onItemClicked(ChatMenuComponent.ChatMenuItem.Block)
        assertNotNull(chat.blockDialog()).onBlockClicked()

        assertNull(chat.blockDialog())
        assertTrue(chat.model.value.composer.blocked)
        gate.complete(Unit)
        assertNull(chat.blockDialog())
        assertEquals(emptyList(), notices)
        assertEquals(listOf(sam.id to true), blocks.asked)
    }

    @Test
    fun whatWasOpenIsRestoredAndClosesWhenTheHeaderSaysBlocked() {
        val open = listOf<Pair<(ChatComponent) -> Unit, (ChatComponent) -> Any?>>(
            { it: ChatComponent -> it.onMessageClicked(MessageKey("b")) } to { it.menuSlot.value.child },
            { it: ChatComponent -> it.onEmojiPanelClicked() } to { it.panelSlot.value.child },
            { it: ChatComponent -> it.onAttachClicked(emptyList()) } to { it.panelSlot.value.child },
            { it: ChatComponent -> it.onMessageClicked(MessageKey("b")); it.messageMenu().onMoreReactionsClicked() } to { it.sheetSlot.value.child },
            { it: ChatComponent -> it.onMessageClicked(MessageKey("b")); it.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Delete) } to { it.dialogSlot.value.child },
        )
        for ((index, step) in open.withIndex()) {
            headerLate = MutableStateFlow(privateHeader.value.copy(peer = sam))
            val state = StateKeeperDispatcher()
            val first = chat(DefaultComponentContext(lifecycle, state, InstanceKeeperDispatcher(), BackDispatcher()))
            step.first(first)
            assertNotNull(step.second(first), "$index")

            val header = MutableStateFlow<ChatHeader?>(null)
            headerLate = header
            val again = chat(DefaultComponentContext(lifecycle, StateKeeperDispatcher(state.save()), InstanceKeeperDispatcher(), BackDispatcher()))
            assertNotNull(step.second(again), "$index, restored")
            header.value = privateHeader.value.copy(peer = sam.copy(blocked = true))
            assertNull(step.second(again), "$index, blocked")
        }
    }

    @Test
    fun savedMessagesHasNoBlock() {
        savedChat = true
        val chat = chat()
        chat.onMoreClicked()
        assertEquals(listOf(ChatMenuComponent.ChatMenuItem.Search), chat.chatMenu().model.value.items)
    }

    @Test
    fun whatIsOpenAndGoesToThePeerClosesWithABlock() {
        privateHeader.value = privateHeader.value.copy(peer = sam)
        val chat = chat()
        val open = listOf<Pair<() -> Unit, () -> Any?>>(
            { chat.onMessageClicked(MessageKey("b")) } to { chat.menuSlot.value.child },
            { chat.onEmojiPanelClicked() } to { chat.panelSlot.value.child },
            { chat.onAttachClicked(emptyList()) } to { chat.panelSlot.value.child },
            { chat.onMicClicked() } to { chat.recorderSlot.value.child },
            { chat.onFilePicked { FileCopy.TooLarge } } to { chat.pageSlot.value.child },
            { chat.onMoreReactionsClicked(MessageKey("b")) } to { chat.sheetSlot.value.child },
        )
        for ((index, step) in open.withIndex()) {
            step.first()
            assertNotNull(step.second(), "$index")
            runBlocking { blocks.block(sam.id) }
            assertNull(step.second(), "$index")
            step.first()
            if (index != 0) assertNull(step.second(), "$index, while blocked")
            runBlocking { blocks.unblock(sam.id) }
        }
        assertEquals(0, voicesSent.size + textsSent.size)
    }

    @Test
    fun theMenuOfAMessageOffersOnlyWhatStaysOnThisPhoneWhileBlocked() {
        statusOfB = DeliveryStatus.Failed
        privateHeader.value = privateHeader.value.copy(peer = sam.copy(blocked = true))
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))

        val menu = chat.messageMenu().model.value
        assertEquals(emptyList(), menu.reactions)
        assertEquals(
            setOf(
                MessageMenuComponent.MessageAction.Copy, MessageMenuComponent.MessageAction.SelectText, MessageMenuComponent.MessageAction.Forward,
                MessageMenuComponent.MessageAction.Info, MessageMenuComponent.MessageAction.Select, MessageMenuComponent.MessageAction.Delete,
            ),
            menu.actions.toSet(),
        )
    }

    @Test
    fun somebodyInTheLiveAreaIsBlockedFromTheirMessageOrNameWithUndo() = runTest(main) {
        liveChat = true
        val lines = MutableStateFlow<List<ChatEntry>>(emptyList())
        liveLines = lines
        val theirs = ChatMessage(MessageKey("a"), "Buy now", mine = false, status = null, at = at, author = alex)
        val yours = ChatMessage(MessageKey("b"), "No", mine = true, status = null, at = at)
        blocks.onChange = { _, on -> lines.value = if (on) listOf(yours) else listOf(theirs, yours) }
        lines.value = listOf(theirs, yours)
        val chat = chat()
        val notices = mutableListOf<ChatComponent.Notice>()
        backgroundScope.launch { chat.notices.collect { notices += it } }

        chat.onMessageClicked(MessageKey("b"))
        assertFalse(MessageMenuComponent.MessageAction.Block in chat.messageMenu().model.value.actions, "yours")
        chat.messageMenu().onDismissed()

        chat.onMessageClicked(MessageKey("a"))
        assertEquals(PeerName("Alex", "371C"), chat.messageMenu().model.value.author)
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Block)
        assertNotNull(chat.blockDialog()).onBlockClicked()
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.Blocked(alex.id, PeerName("Alex", "371C"))), notices)
        chat.onUndoBlockClicked(alex.id)
        assertEquals(listOf(alex.id to true, alex.id to false), blocks.asked)

        blocks.stores = false
        chat.onAuthorClicked(MessageKey("a"))
        chat.authorMenu().component.onBlockClicked()
        assertNotNull(chat.blockDialog()).onBlockClicked()
        assertNull(chat.blockDialog())
        assertEquals<ChatComponent.Notice>(ChatComponent.Notice.NotSaved, notices.last())
    }

    @Test
    fun whatWasOpenOnAMessageOfSomebodyBlockedInTheLiveAreaCloses() {
        liveChat = true
        val lines = MutableStateFlow<List<ChatEntry>>(
            listOf(ChatMessage(MessageKey("a"), "Buy now", mine = false, status = null, at = at, author = alex)),
        )
        liveLines = lines
        val chat = chat()
        chat.onMessageSwiped(MessageKey("a"))
        assertNotNull(chat.model.value.composer.reply)
        chat.onMessageClicked(MessageKey("a"))

        lines.value = emptyList()

        assertNull(chat.menuSlot.value.child)
        assertNull(chat.model.value.composer.reply)
        assertNull(chat.model.value.selection)
    }

    private fun ChatComponent.messageMenu(): MessageMenuComponent =
        assertIs<ChatComponent.Menu.Message>(menuSlot.value.child?.instance).component

    private fun ChatComponent.emojiPanel() =
        assertIs<ChatComponent.Panel.Emoji>(panelSlot.value.child?.instance).component

    @Test
    fun theEmojiButtonOpensThePanelAndAddsEmojiToTheText() {
        val chat = chat()
        chat.type("Hi ")

        chat.onEmojiPanelClicked()
        chat.emojiPanel().onEmojiClicked("👋🏽")
        chat.emojiPanel().onEmojiClicked("🇬🇪")

        assertEquals("Hi 👋🏽🇬🇪", chat.model.value.composer.text)
        assertFalse(chat.emojiPanel().model.value.groups.flatMap { it.emoji }.any { it.mine }, "nothing is yours here")
    }

    @Test
    fun backspaceInThePanelDeletesTheWholeLastEmoji() {
        val chat = chat()
        chat.type("ok 👨‍👩‍👧‍👦")
        chat.onEmojiPanelClicked()

        chat.emojiPanel().onBackspaceClicked()
        assertEquals("ok ", chat.model.value.composer.text)
        chat.emojiPanel().onBackspaceClicked()
        assertEquals("ok", chat.model.value.composer.text)
    }

    @Test
    fun thePanelTypesAndDeletesAtTheCursor() {
        val chat = chat()
        chat.type("Hi there")
        chat.onCursorChanged(2, 2, edited = null)
        chat.onEmojiPanelClicked()

        chat.emojiPanel().onEmojiClicked("👋🏽")
        chat.emojiPanel().onEmojiClicked("🇬🇪")
        assertEquals("Hi👋🏽🇬🇪 there", chat.model.value.composer.text, "both at the cursor, in order")

        chat.emojiPanel().onBackspaceClicked()
        assertEquals("Hi👋🏽 there", chat.model.value.composer.text)

        chat.onCursorChanged(0, 2, edited = null)
        chat.emojiPanel().onEmojiClicked("🔥")
        assertEquals("🔥👋🏽 there", chat.model.value.composer.text, "a selection is replaced")
    }

    @Test
    fun aCursorFromBeforeTheTextWasSentCountsAsTheEnd() {
        val chat = chat()
        chat.type("Hi there")
        chat.onCursorChanged(8, 8, edited = null)
        chat.onSendClicked()
        assertEquals("", chat.model.value.composer.text)

        chat.onEmojiPanelClicked()
        chat.emojiPanel().onBackspaceClicked()
        chat.emojiPanel().onEmojiClicked("🔥")
        assertEquals("🔥", chat.model.value.composer.text)
    }

    @Test
    fun aRestoredDraftTakesEmojiAtItsEnd() {
        val drafts = testChatDrafts()
        chat(drafts = drafts).type("draft ")

        val again = chat(DefaultComponentContext(lifecycle, backHandler = BackDispatcher()), drafts)
        again.onEmojiPanelClicked()
        again.emojiPanel().onEmojiClicked("🔥")
        assertEquals("draft 🔥", again.model.value.composer.text)
    }

    @Test
    fun theKeyboardTheButtonAgainOrBackCloseThePanel() {
        val chat = chat()

        chat.onEmojiPanelClicked()
        chat.onComposerFocused()
        assertNull(chat.panelSlot.value.child, "focusing the field brings the keyboard back")

        chat.onEmojiPanelClicked()
        chat.onEmojiPanelClicked()
        assertNull(chat.panelSlot.value.child, "the button toggles")

        chat.onEmojiPanelClicked()
        assertTrue(back.back())
        assertNull(chat.panelSlot.value.child, "back closes the panel before it leaves the chat")
        assertTrue(outputs.isEmpty())
    }

    @Test
    fun backClosesTheMessageMenuBeforeThePanelUnderIt() {
        val chat = chat()
        chat.onEmojiPanelClicked()
        chat.onMessageClicked(MessageKey("a"))

        assertTrue(back.back())
        assertNull(chat.menuSlot.value.child, "the menu is on top")
        chat.emojiPanel()

        assertTrue(back.back())
        assertNull(chat.panelSlot.value.child)
        assertFalse(back.back())
    }

    @Test
    fun theMenuOrderHoldsAfterTheOpenPanelAndMenuAreRestored() {
        val state = StateKeeperDispatcher()
        val first = chat(DefaultComponentContext(lifecycle, state, InstanceKeeperDispatcher(), BackDispatcher()))
        first.onEmojiPanelClicked()
        first.onMessageClicked(MessageKey("a"))

        val again = chat(DefaultComponentContext(lifecycle, StateKeeperDispatcher(state.save()), InstanceKeeperDispatcher(), back))
        again.emojiPanel()
        again.messageMenu()
        assertTrue(back.back())
        assertNull(again.menuSlot.value.child)
        again.emojiPanel()
    }

    @Test
    fun aTapOpensTheMessageMenuWithWhatWorksToday() {
        val chat = chat()

        chat.onMessageClicked(MessageKey("b"))

        val menu = chat.messageMenu().model.value
        assertEquals(ChatComponent.Body.Text("On my way"), menu.bubble.body)
        assertTrue(menu.bubble.mine)
        assertEquals(
            listOf(
                MessageMenuComponent.MessageAction.Reply,
                MessageMenuComponent.MessageAction.Copy,
                MessageMenuComponent.MessageAction.SelectText,
                MessageMenuComponent.MessageAction.Forward,
                MessageMenuComponent.MessageAction.Edit,
                MessageMenuComponent.MessageAction.Info,
                MessageMenuComponent.MessageAction.Select,
                MessageMenuComponent.MessageAction.Delete,
            ),
            menu.actions,
        )
        assertEquals(QuickReaction.entries, menu.reactions.map { it.reaction })
        assertEquals(listOf(QuickReaction.ThumbsUp), menu.reactions.filter { it.mine }.map { it.reaction }, "yours pressed")
        assertTrue(menu.moreReactions, "the \"+\" opens the emoji picker")
    }

    @Test
    fun aQuickReactionClosesTheMenuAndAChipTapTogglesYours() {
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))

        chat.messageMenu().onReactionClicked(QuickReaction.RedHeart)
        assertNull(chat.menuSlot.value.child)
        chat.onReactionClicked(MessageKey("b"), "👍")

        assertEquals(listOf(MessageKey("b") to listOf("👍", "❤️"), MessageKey("b") to emptyList()), reacted)
    }

    @Test
    fun thePlusOpensTheEmojiPickerAndAnEmojiReactsAndClosesIt() {
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))

        chat.messageMenu().onMoreReactionsClicked()

        assertNull(chat.menuSlot.value.child, "the menu closes")
        val picker = assertIs<ChatComponent.Sheet.EmojiPicker>(chat.sheetSlot.value.child?.instance).component
        val recent = picker.model.value.groups.first().emoji
        assertEquals("👍", recent.first().emoji)
        assertTrue(recent.first().mine, "yours are highlighted, so a tap removes them")

        picker.onQueryChanged("fire")
        val fire = picker.model.value.groups.single().emoji.first { it.name == "fire" }
        picker.onEmojiClicked(fire.emoji)

        assertNull(chat.sheetSlot.value.child, "the sheet closes after a tap")
        assertEquals(listOf(MessageKey("b") to listOf("👍", "🔥")), reacted)
    }

    @Test
    fun dismissingTheEmojiPickerChangesNothing() {
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))
        chat.messageMenu().onMoreReactionsClicked()

        assertIs<ChatComponent.Sheet.EmojiPicker>(chat.sheetSlot.value.child?.instance).component.onDismissed()

        assertNull(chat.sheetSlot.value.child)
        assertTrue(reacted.isEmpty())
    }

    @Test
    fun theMoreChipShowsWhoReactedYouFirst() {
        val chat = chat()

        chat.onMoreReactionsClicked(MessageKey("b"))

        val sheet = assertIs<ChatComponent.Sheet.Reactions>(chat.sheetSlot.value.child?.instance).component
        val model = sheet.model.value
        assertEquals(2, model.count)
        assertEquals(ChatComponent.Body.Text("On my way"), model.body)
        assertEquals(
            listOf(
                ReactionsComponent.Row(mine = true, name = null, initial = "R", colorIndex = 4, avatar = Avatar.Shape(0, 0), emoji = listOf("👍")),
                ReactionsComponent.Row(
                    mine = false,
                    name = PeerName(nickname = null, code = "3F2A"),
                    initial = "3",
                    colorIndex = 0x3F % 8,
                    avatar = null,
                    emoji = listOf("🔥"),
                ),
            ),
            model.rows,
        )
    }

    @Test
    fun whoReactedFollowsTheNicknameAndTheAvatarOfThePeer() {
        val chat = chat()
        chat.onMoreReactionsClicked(MessageKey("b"))
        val sheet = assertIs<ChatComponent.Sheet.Reactions>(chat.sheetSlot.value.child?.instance).component

        val fox = Avatar.Emoji(index = 5, color = 1)
        privateHeader.value = privateHeader.value.copy(peer = alex.copy(avatar = fox))

        val row = sheet.model.value.rows.last()
        assertEquals(PeerName("Alex", "371C") to fox, row.name to row.avatar)
        assertEquals("A", row.initial)
        assertEquals(PeerName("Alex", "371C") to fox, chat.model.value.peer.let { it.name to it.avatar }, "the header too")
    }

    @Test
    fun whoReactedRemovesYoursAndItsAddOpensThePicker() {
        val chat = chat()
        chat.onMoreReactionsClicked(MessageKey("b"))
        val sheet = assertIs<ChatComponent.Sheet.Reactions>(chat.sheetSlot.value.child?.instance).component

        sheet.onRemoveClicked("🔥")
        assertTrue(reacted.isEmpty(), "the peer's emoji is not yours to remove")
        sheet.onRemoveClicked("👍")
        assertEquals(listOf(MessageKey("b") to emptyList<String>()), reacted)
        assertIs<ChatComponent.Sheet.Reactions>(chat.sheetSlot.value.child?.instance, "the peer's row is still there")

        sheet.onAddClicked()
        assertIs<ChatComponent.Sheet.EmojiPicker>(chat.sheetSlot.value.child?.instance)
    }

    @Test
    fun selectTextPutsTheTextOnASheetThatClosesWithItsMessage() {
        liveChat = true
        val lines = MutableStateFlow<List<ChatEntry>>(listOf(ChatMessage(MessageKey("a"), "Gate 4, code 77", mine = false, status = null, at = at, author = alex)))
        liveLines = lines
        val chat = chat()
        fun open(): SelectTextComponent {
            chat.onMessageClicked(MessageKey("a"))
            chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.SelectText)
            assertNull(chat.menuSlot.value.child)
            return assertIs<ChatComponent.Sheet.SelectText>(chat.sheetSlot.value.child?.instance).component
        }

        assertEquals("Gate 4, code 77", open().model.value.text)
        assertNull(chat.model.value.selection)
        open().onDismissed()
        assertNull(chat.sheetSlot.value.child)

        open()
        lines.value = emptyList()
        assertNull(chat.sheetSlot.value.child)
    }

    /** A long text is read for a while, and the full window goes on with the new messages. */
    @Test
    fun theTextSheetStaysWhileItsMessageIsOnlyOutOfTheWindow() {
        liveChat = true
        val lines = MutableStateFlow<List<ChatEntry>>(
            List(20) { ChatMessage(MessageKey("m$it"), "line $it", mine = false, status = null, at = at + it.seconds, author = alex) },
        )
        liveLines = lines
        history.side = 5
        val chat = chat()
        chat.onMessageClicked(MessageKey("m19"))
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.SelectText)

        runBlocking { history.opened!!.goTo(HistoryPlace.Message(MessageKey("m2"))) }
        assertTrue(chat.model.value.items.none { it.id == "m19" })
        assertIs<ChatComponent.Sheet.SelectText>(chat.sheetSlot.value.child?.instance)

        lines.value = lines.value.dropLast(1)
        assertNull(chat.sheetSlot.value.child, "deleted out of the window")
    }

    @Test
    fun aRestoredTextSheetWithoutItsMessageCloses() {
        liveChat = true
        val lines = MutableStateFlow<List<ChatEntry>>(listOf(ChatMessage(MessageKey("a"), "Gate 4", mine = false, status = null, at = at, author = alex)))
        liveLines = lines
        val state = StateKeeperDispatcher()
        val first = chat(DefaultComponentContext(lifecycle, state, InstanceKeeperDispatcher(), BackDispatcher()))
        first.onMessageClicked(MessageKey("a"))
        first.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.SelectText)
        val saved = state.save()

        lines.value = emptyList()
        val again = chat(DefaultComponentContext(lifecycle, StateKeeperDispatcher(saved), InstanceKeeperDispatcher(), BackDispatcher()))

        assertNull(again.sheetSlot.value.child)
    }

    private fun ChatComponent.linkMenu() = assertIs<ChatComponent.Menu.Link>(menuSlot.value.child?.instance)

    @Test
    fun aLongPressOnALinkOffersOpenAndCopy() {
        val chat = chat()
        val notices = noticesOf(chat)
        val link = LinkMenuComponent.Model("example.com", "https://example.com")

        chat.onLinkLongPressed(MessageKey("b"), link.text, link.url)
        assertEquals(MessageKey("b") to link, chat.linkMenu().message to chat.linkMenu().component.model.value)
        assertNull(chat.model.value.selection, "the message is not selected")
        chat.linkMenu().component.onOpenClicked()
        assertNull(chat.menuSlot.value.child)
        assertEquals(emptyList(), notices)

        chat.onLinkLongPressed(MessageKey("b"), link.text, link.url)
        chat.linkMenu().component.onCopyClicked()
        assertNull(chat.menuSlot.value.child)
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.Copied), notices)

        chat.onMessageLongPressed(MessageKey("b"))
        chat.onLinkLongPressed(MessageKey("b"), link.text, link.url)
        assertNull(chat.menuSlot.value.child, "not while selecting")
    }

    @Test
    fun theLinkMenuIsRestoredAndClosesWithItsMessage() {
        liveChat = true
        val lines = MutableStateFlow<List<ChatEntry>>(listOf(ChatMessage(MessageKey("a"), "example.com", mine = false, status = null, at = at, author = alex)))
        liveLines = lines
        val state = StateKeeperDispatcher()
        chat(DefaultComponentContext(lifecycle, state, InstanceKeeperDispatcher(), BackDispatcher()))
            .onLinkLongPressed(MessageKey("a"), "example.com", "https://example.com")

        val again = chat(DefaultComponentContext(lifecycle, StateKeeperDispatcher(state.save()), InstanceKeeperDispatcher(), BackDispatcher()))
        assertEquals("https://example.com", again.linkMenu().component.model.value.url)
        lines.value = emptyList()
        assertNull(again.menuSlot.value.child)
    }

    @Test
    fun copyFromTheMenuSaysCopiedOnce() {
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onMessageClicked(MessageKey("b"))

        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Copy)

        assertNull(chat.menuSlot.value.child)
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.Copied), notices)
    }

    @Test
    fun copyFromTheSelectionSaysCopiedAndEndsTheSelection() {
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onMessageLongPressed(MessageKey("b"))

        chat.onSelectionActionClicked(ChatComponent.SelectionAction.Copy)

        assertNull(chat.model.value.selection)
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.Copied), notices)
    }

    @Test
    fun infoClosesTheMenuAndOpensTheSheet() {
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))

        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Info)

        assertNull(chat.menuSlot.value.child)
        val info = assertIs<ChatComponent.Sheet.Info>(chat.sheetSlot.value.child?.instance).component
        assertEquals(ChatComponent.Body.Text("On my way"), info.model.value.body)
        assertEquals(MessageStatus.Sent, info.model.value.status)

        info.onDismissed()
        assertNull(chat.sheetSlot.value.child)
    }

    @Test
    fun selectStartsSelectionAndBackEndsIt() {
        val chat = chat()
        chat.onMessageClicked(MessageKey("a"))

        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Select)
        assertNull(chat.menuSlot.value.child)
        assertEquals(1, chat.model.value.selection?.count)

        chat.onMessageClicked(MessageKey("b"))
        assertEquals("Are you at the gate?\nOn my way", chat.model.value.selection?.copyText)

        assertTrue(back.back(), "back ends selection mode")
        assertNull(chat.model.value.selection)
        assertFalse(back.back(), "then back leaves the chat")
    }

    @Test
    fun aLongPressStartsSelectionWithoutTheMenu() {
        val chat = chat()

        chat.onMessageLongPressed(MessageKey("a"))

        assertNull(chat.menuSlot.value.child, "Telegram for Android: long press selects, the tap opens the menu")
        assertEquals(1, chat.model.value.selection?.count)

        chat.onMessageLongPressed(MessageKey("b"))
        assertEquals(2, chat.model.value.selection?.count)
        chat.onMessageLongPressed(MessageKey("b"))
        assertEquals(1, chat.model.value.selection?.count, "a second long press toggles it off")
    }

    @Test
    fun aTapWhileSelectingTogglesInsteadOfOpeningTheMenu() {
        val chat = chat()
        chat.onMessageLongPressed(MessageKey("a"))

        chat.onMessageClicked(MessageKey("b"))

        assertNull(chat.menuSlot.value.child)
        assertEquals(2, chat.model.value.selection?.count)
    }

    @Test
    fun forwardFromTheMenuOpensTheSheetAndSavingEndsWithASnackbar() {
        val chat = chat()
        val notices = mutableListOf<ChatComponent.Notice>()
        chat.notices.onEach { notices += it }.launchIn(TestScope(UnconfinedTestDispatcher()))
        chat.onMessageClicked(MessageKey("a"))

        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Forward)
        val forward = assertIs<ChatComponent.Sheet.Forward>(chat.sheetSlot.value.child?.instance).component
        assertEquals(ChatComponent.Body.Text("Are you at the gate?"), forward.model.value.body)
        forward.onTargetClicked(ChatId(9))
        hold = CompletableDeferred()
        forward.onSendClicked()

        assertNull(chat.sheetSlot.value.child, "the sheet closes on Send")
        assertEquals(emptyList(), notices, "no success before the text is stored")
        hold?.complete(Unit)
        assertEquals(listOf(SavedItem("Are you at the gate?", from = "3F2A")), savedItems, "the peer's message keeps its author")
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.Forwarded(1, toSavedOnly = true)), notices)
    }

    private fun noticeAfterSavingBoth(): ChatComponent.Notice {
        val chat = chat()
        val notices = mutableListOf<ChatComponent.Notice>()
        chat.notices.onEach { notices += it }.launchIn(TestScope(UnconfinedTestDispatcher()))
        chat.onMessageLongPressed(MessageKey("b"))
        chat.onMessageClicked(MessageKey("a"))
        chat.onSelectionActionClicked(ChatComponent.SelectionAction.Forward)
        val forward = assertIs<ChatComponent.Sheet.Forward>(chat.sheetSlot.value.child?.instance).component
        forward.onTargetClicked(ChatId(9))
        forward.onSendClicked()
        return notices.single()
    }

    @Test
    fun aForwardThatStoredNothingSaysSo() {
        refused = setOf("Are you at the gate?", "On my way")

        assertEquals(ChatComponent.Notice.ForwardFailed(some = false, toSavedOnly = true), noticeAfterSavingBoth())
    }

    @Test
    fun aForwardThatStoredOnlyAPartSaysSo() {
        refused = setOf("On my way")

        assertEquals(ChatComponent.Notice.ForwardFailed(some = true, toSavedOnly = true), noticeAfterSavingBoth())
    }

    @Test
    fun forwardFromTheSelectionSendsInListOrderAndEndsSelection() {
        val chat = chat()
        chat.onMessageLongPressed(MessageKey("b"))
        chat.onMessageClicked(MessageKey("a"))
        assertEquals(
            listOf(ChatComponent.SelectionAction.Copy, ChatComponent.SelectionAction.Forward, ChatComponent.SelectionAction.Delete),
            chat.model.value.selection?.actions,
        )

        chat.onSelectionActionClicked(ChatComponent.SelectionAction.Forward)
        val forward = assertIs<ChatComponent.Sheet.Forward>(chat.sheetSlot.value.child?.instance).component
        assertEquals(2, forward.model.value.count)
        forward.onTargetClicked(ChatId(9))
        forward.onSendClicked()

        assertEquals(listOf("Are you at the gate?", "On my way"), savedItems.map { it.text })
        assertEquals(listOf("3F2A", null), savedItems.map { it.from }, "your own message has no author label")
        assertNull(chat.model.value.selection)
    }

    @Test
    fun copyEndsSelection() {
        val chat = chat()
        chat.onMessageLongPressed(MessageKey("a"))

        chat.onSelectionActionClicked(ChatComponent.SelectionAction.Copy)

        assertNull(chat.model.value.selection)
    }

    @Test
    fun muteInTheChatMenuMutesTheChatAndTheMenuThenOffersUnmute() {
        val chat = chat()

        chat.onMoreClicked()
        assertIs<ChatComponent.Menu.Chat>(chat.menuSlot.value.child?.instance).component
            .onItemClicked(ChatMenuComponent.ChatMenuItem.Mute)

        assertNull(chat.menuSlot.value.child)
        assertEquals(listOf(setOf(ChatId(1)) to true), mutedAsked)
        assertTrue(chat.model.value.peer.muted)

        chat.onMoreClicked()
        val menu = assertIs<ChatComponent.Menu.Chat>(chat.menuSlot.value.child?.instance).component
        assertTrue(ChatMenuComponent.ChatMenuItem.Unmute in menu.model.value.items)
        assertFalse(ChatMenuComponent.ChatMenuItem.Mute in menu.model.value.items)
        menu.onItemClicked(ChatMenuComponent.ChatMenuItem.Unmute)

        assertEquals(listOf(setOf(ChatId(1)) to true, setOf(ChatId(1)) to false), mutedAsked)
        assertFalse(chat.model.value.peer.muted)
    }

    @Test
    fun clearHistoryAsksFirstThenDeletesEveryMessageOnThisPhoneOnly() {
        val chat = chat()

        chat.onMoreClicked()
        assertIs<ChatComponent.Menu.Chat>(chat.menuSlot.value.child?.instance).component
            .onItemClicked(ChatMenuComponent.ChatMenuItem.ClearHistory)
        assertNull(chat.menuSlot.value.child)
        val cancel = assertIs<ChatComponent.Dialog.ClearHistory>(chat.dialogSlot.value.child?.instance).component
        assertEquals("3F2A", cancel.peer.code)
        cancel.onCancelClicked()

        assertNull(chat.dialogSlot.value.child)
        assertEquals(emptyList(), history.cleared, "Cancel deletes nothing")

        chat.onMoreClicked()
        assertIs<ChatComponent.Menu.Chat>(chat.menuSlot.value.child?.instance).component
            .onItemClicked(ChatMenuComponent.ChatMenuItem.ClearHistory)
        assertIs<ChatComponent.Dialog.ClearHistory>(chat.dialogSlot.value.child?.instance).component.onClearClicked()

        assertNull(chat.dialogSlot.value.child)
        assertEquals(listOf(ChatId(1)), history.cleared)
    }

    @Test
    fun theTitleAndViewProfileOpenTheProfile() {
        val chat = chat()

        chat.onTitleClicked()
        chat.onMoreClicked()
        val menu = assertIs<ChatComponent.Menu.Chat>(chat.menuSlot.value.child?.instance).component
        assertEquals(
            listOf(
                ChatMenuComponent.ChatMenuItem.ViewProfile,
                ChatMenuComponent.ChatMenuItem.Search,
                ChatMenuComponent.ChatMenuItem.Mute,
                ChatMenuComponent.ChatMenuItem.ClearHistory,
            ),
            menu.model.value.items,
        )
        menu.onItemClicked(ChatMenuComponent.ChatMenuItem.ViewProfile)

        assertNull(chat.menuSlot.value.child)
        assertEquals(listOf<ChatComponent.Output>(ChatComponent.Output.OpenProfile(ChatId(1)), ChatComponent.Output.OpenProfile(ChatId(1))), outputs)
    }

    @Test
    fun backLeavesTheChatAndBackPressClosesTheMenuFirst() {
        val chat = chat()
        chat.onMoreClicked()

        assertTrue(back.back(), "the menu closes")
        assertNull(chat.menuSlot.value.child)

        chat.onBackClicked()
        assertEquals(listOf<ChatComponent.Output>(ChatComponent.Output.Back), outputs)
    }

    private fun ChatComponent.deleteDialog(): DeleteMessagesComponent =
        assertIs<ChatComponent.Dialog.DeleteMessages>(dialogSlot.value.child?.instance).component

    @Test
    fun deleteFromTheMenuOffersDeleteForEveryoneForYourMessage() {
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))

        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Delete)

        assertNull(chat.menuSlot.value.child)
        val dialog = chat.deleteDialog()
        assertEquals(DeleteMessagesComponent.Model(1, PeerName(null, "3F2A"), forEveryoneOffered = true), dialog.model.value)
        dialog.onForEveryoneToggled()
        assertTrue(dialog.model.value.forEveryone)
        dialog.onDeleteClicked()

        assertNull(chat.dialogSlot.value.child)
        assertEquals(listOf(listOf(MessageKey("b")) to true), deleted)
    }

    @Test
    fun aRefusedDeleteForEveryoneShowsANotice() {
        refuseDelete = true
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onMessageClicked(MessageKey("b"))
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Delete)
        val dialog = chat.deleteDialog()
        dialog.onForEveryoneToggled()

        dialog.onDeleteClicked()

        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.DeleteFailed), notices)
        assertEquals(listOf(ChatId(1)), askedIn)
    }

    @Test
    fun aSelectionWithThePeersMessageIsDeletedOnThisPhoneOnly() {
        val chat = chat()
        chat.onMessageLongPressed(MessageKey("a"))
        chat.onMessageLongPressed(MessageKey("b"))

        chat.onSelectionActionClicked(ChatComponent.SelectionAction.Delete)

        val dialog = chat.deleteDialog()
        assertEquals(2, dialog.model.value.count)
        assertFalse(dialog.model.value.forEveryoneOffered, "Sam's message cannot be deleted on Sam's phone")
        dialog.onForEveryoneToggled()
        assertFalse(dialog.model.value.forEveryone)
        dialog.onCancelClicked()
        assertNull(chat.dialogSlot.value.child)
        assertEquals(2, chat.model.value.selection?.count, "cancel keeps the selection")
        assertEquals(emptyList(), deleted)

        chat.onSelectionActionClicked(ChatComponent.SelectionAction.Delete)
        chat.deleteDialog().onDeleteClicked()
        assertEquals(listOf(listOf(MessageKey("a"), MessageKey("b")) to false), deleted)
        assertNull(chat.model.value.selection)
    }

    @Test
    fun theMicOpensTheRecorderAndASentNoteClosesIt() {
        val chat = chat()
        assertEquals(ChatComponent.Voice.Available, chat.model.value.composer.voice)

        chat.onMicPressed()
        assertNotNull(chat.recorderSlot.value.child)
        chat.onMicPressed()
        assertNotNull(chat.recorderSlot.value.child, "a second press opens no second recorder")

        recorderOutput!!(VoiceRecorderComponent.Output.Sent("0:04", emptyList(), "draft-x"))

        assertNull(chat.recorderSlot.value.child)
    }

    /** A screen reader's double tap or a keyboard: no finger holds the mic, so the recorder opens hands free. */
    @Test
    fun aClickOnTheMicOpensTheRecorderHandsFreeAndAPressDoesNot() {
        val chat = chat()

        chat.onMicClicked()
        assertNotNull(chat.recorderSlot.value.child)
        recorderOutput!!(VoiceRecorderComponent.Output.Cancelled)
        chat.onMicPressed()

        assertEquals(listOf(true, false), recorderHandsFree)
    }

    @Test
    fun aNoteDoesNotPlayWhileTheRecorderIsOpen() {
        voiceIn = true
        val chat = chat()

        chat.onMicPressed()
        chat.onVoiceClicked(MessageKey("v"))
        assertTrue(player.started.isEmpty(), "the recorder has the audio")

        recorderOutput!!(VoiceRecorderComponent.Output.Cancelled)
        chat.onVoiceClicked(MessageKey("v"))
        assertEquals(1, player.started.size)
    }

    @Test
    fun aHoldThatRecordedNothingShowsWhy() {
        val chat = chat()
        val notices = noticesOf(chat)

        chat.onMicPressed()
        recorderOutput!!(VoiceRecorderComponent.Output.Unavailable(VoiceRecorderComponent.Reason.MicrophoneDenied))

        assertNull(chat.recorderSlot.value.child)
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.VoiceUnavailable(VoiceRecorderComponent.Reason.MicrophoneDenied)), notices)
    }

    @Test
    fun aTapOnTheMicSaysToHoldIt() {
        val chat = chat()
        val notices = noticesOf(chat)

        chat.onMicPressed()
        recorderOutput!!(VoiceRecorderComponent.Output.TooShort)

        assertNull(chat.recorderSlot.value.child)
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.HoldToRecord), notices)
    }

    @Test
    fun backClosesTheRecorderAndKeepsTheChat() {
        val chat = chat()
        chat.onMicPressed()

        assertTrue(back.back())

        assertNull(chat.recorderSlot.value.child)
        assertTrue(outputs.isEmpty())
    }

    private fun ChatComponent.openSearch() {
        onMoreClicked()
        assertIs<ChatComponent.Menu.Chat>(menuSlot.value.child?.instance).component
            .onItemClicked(ChatMenuComponent.ChatMenuItem.Search)
    }

    private fun ChatComponent.highlighted(): List<MessageKey> =
        model.value.items.filterIsInstance<ChatComponent.Item.Message>().filter { it.highlighted }.map { it.key }

    @Test
    fun searchFromTheMenuStartsEmptyAndMatchesNothing() {
        val chat = chat()

        chat.openSearch()

        assertNull(chat.menuSlot.value.child)
        val search = chat.model.value.search
        assertEquals(ChatComponent.Search(query = "", count = 0, position = 0, canGoOlder = false, canGoNewer = false), search)
        assertEquals(emptyList(), chat.highlighted())
    }

    @Test
    fun aQueryHighlightsTheNewestMatchAndUpGoesOlder() {
        val chat = chat()
        chat.openSearch()

        chat.onSearchQueryChanged("  O ")
        main.scheduler.advanceTimeBy(300)

        // "Are you at the gate?" and "On my way" both hold an "o"; the newest is current, "1 of 2".
        assertEquals(ChatComponent.Search("  O ", count = 2, position = 1, canGoOlder = true, canGoNewer = false), chat.model.value.search)
        assertEquals(listOf(MessageKey("b")), chat.highlighted())

        chat.onSearchOlderClicked()
        assertEquals(2, chat.model.value.search?.position)
        assertEquals(listOf(MessageKey("a")), chat.highlighted())
        chat.onSearchOlderClicked()
        assertEquals(listOf(MessageKey("a")), chat.highlighted(), "nothing older than the oldest match")

        chat.onSearchNewerClicked()
        assertEquals(listOf(MessageKey("b")), chat.highlighted())
    }

    @Test
    fun aQueryThatMatchesNothingShowsZero() {
        val chat = chat()
        chat.openSearch()

        chat.onSearchQueryChanged("tent")
        main.scheduler.advanceTimeBy(300)

        assertEquals(ChatComponent.Search("tent", count = 0, position = 0, canGoOlder = false, canGoNewer = false), chat.model.value.search)
        assertEquals(emptyList(), chat.highlighted())
    }

    @Test
    fun backClosesSelectionThenTheSearchThenLeaves() {
        val chat = chat()
        chat.onMessageLongPressed(MessageKey("a"))
        chat.openSearch()
        assertNull(chat.model.value.selection, "opening the search ends selection mode")

        chat.onSearchQueryChanged("gate")
        main.scheduler.advanceTimeBy(300)
        chat.onMessageLongPressed(MessageKey("b"))

        assertTrue(back.back(), "selection first")
        assertNull(chat.model.value.selection)
        assertTrue(back.back(), "then the search")
        assertNull(chat.model.value.search)
        assertEquals(emptyList(), chat.highlighted())
        assertFalse(back.back(), "then back leaves the chat")
    }

    @Test
    fun closeEndsTheSearch() {
        val chat = chat()
        chat.openSearch()
        chat.onSearchQueryChanged("way")
        main.scheduler.advanceTimeBy(300)

        chat.onSearchClosed()

        assertNull(chat.model.value.search)
        assertEquals(emptyList(), chat.highlighted())
    }

    @Test
    fun aRefusedReactionShowsANotice() {
        reactionResult = SetReactionsResult.Invalid
        val chat = chat()
        val notices = noticesOf(chat)

        chat.onReactionClicked(MessageKey("b"), "👍")

        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.ReactionFailed), notices)
        assertEquals(listOf(ChatId(1)), askedIn)
    }

    @Test
    fun aNinthReactionFromTheQuickRowSaysWhyOnce() {
        mineOnB = FULL
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onMessageClicked(MessageKey("b"))

        chat.messageMenu().onReactionClicked(QuickReaction.FoldedHands)

        assertNull(chat.menuSlot.value.child, "the menu closes as for any reaction")
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.ReactionLimit(8)), notices)
        assertTrue(reacted.isEmpty())
    }

    @Test
    fun aNinthReactionFromTheEmojiPickerSaysWhyOnce() {
        mineOnB = FULL
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onMessageClicked(MessageKey("b"))
        chat.messageMenu().onMoreReactionsClicked()

        assertIs<ChatComponent.Sheet.EmojiPicker>(chat.sheetSlot.value.child?.instance).component.onEmojiClicked("🚀")

        assertNull(chat.sheetSlot.value.child, "the sheet closes as for any reaction")
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.ReactionLimit(8)), notices)
        assertTrue(reacted.isEmpty())
    }

    @Test
    fun aNinthReactionFromThePeersChipSaysWhyOnce() {
        mineOnB = FULL
        val chat = chat()
        val notices = noticesOf(chat)

        chat.onReactionClicked(MessageKey("b"), "🔥")

        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.ReactionLimit(8)), notices)
        assertTrue(reacted.isEmpty())
    }

    @Test
    fun removingOneOfYoursAtTheLimitSaysNothing() {
        mineOnB = FULL
        val chat = chat()
        val notices = noticesOf(chat)

        chat.onReactionClicked(MessageKey("b"), "👍")

        assertEquals(listOf(MessageKey("b") to FULL - "👍"), reacted)
        assertTrue(notices.isEmpty())
    }

    @Test
    fun aRefusalIsNotShownAgainAfterTheStateIsRestored() {
        mineOnB = FULL
        val instances = InstanceKeeperDispatcher()
        val firstState = StateKeeperDispatcher()
        val first = chat(DefaultComponentContext(lifecycle, firstState, instances, back))
        val seen = noticesOf(first)
        first.onReactionClicked(MessageKey("b"), "🔥")
        assertEquals(1, seen.size)

        // A configuration change: the store is retained, the component and the UI's collector are new.
        val saved = firstState.save()
        val again = chat(DefaultComponentContext(lifecycle, StateKeeperDispatcher(saved), instances, BackDispatcher()))
        val after = noticesOf(again)

        assertTrue(after.isEmpty(), "the old refusal does not come back")
        again.onReactionClicked(MessageKey("b"), "🔥")
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.ReactionLimit(8)), after, "a new tap still says why")
    }

    private fun noticesOf(chat: ChatComponent): List<ChatComponent.Notice> {
        val notices = mutableListOf<ChatComponent.Notice>()
        chat.notices.onEach { notices += it }.launchIn(TestScope(UnconfinedTestDispatcher()))
        return notices
    }

    private companion object {
        /** Eight of yours on "b": not the peer's 🔥, not 🙏 from the quick row, not 🚀. */
        val FULL = listOf("👍", "❤️", "😂", "😮", "😢", "🎉", "👀", "💯")
    }

    @Test
    fun untilTheHeaderIsLoadedNothingOfAPrivateChatIsOffered() {
        val header = MutableStateFlow<ChatHeader?>(null)
        headerLate = header
        val chat = chat()
        assertNull(chat.model.value.kind)

        chat.onTitleClicked()
        chat.onMoreClicked()
        chat.onMessageClicked(MessageKey("b"))
        chat.onMessageSwiped(MessageKey("b"))
        chat.onReactionClicked(MessageKey("b"), "👍")
        chat.onMoreReactionsClicked(MessageKey("b"))

        assertEquals(emptyList(), outputs)
        assertNull(chat.menuSlot.value.child)
        assertNull(chat.sheetSlot.value.child)
        assertNull(chat.model.value.composer.reply)
        assertEquals(emptyList(), reacted)
        chat.onMessageLongPressed(MessageKey("b"))
        assertNull(chat.model.value.selection, "it may be the Live area")

        header.value = ChatHeader(ChatId(1), ChatKind.Private("3F2A"), nearby = true)
        chat.onTitleClicked()
        assertEquals(listOf<ChatComponent.Output>(ChatComponent.Output.OpenProfile(ChatId(1))), outputs)
    }

    @Test
    fun savedMessagesHasNoProfileOrInfoAndDeletesOnThisPhoneOnly() {
        savedChat = true
        val chat = chat()

        val model = chat.model.value
        assertEquals(ChatKind.Saved, model.kind)
        assertTrue(model.canReply)
        assertEquals(ChatComponent.SystemEvent.OnlyOnThisPhone, (model.items.first() as ChatComponent.Item.System).event)
        val messages = model.items.filterIsInstance<ChatComponent.Item.Message>()
        assertTrue(messages.all { it.mine && it.status == null }, "a note has no status")
        assertEquals(listOf("3F2A", null), messages.map { it.forwardedFrom })

        chat.onTitleClicked()
        assertEquals(emptyList(), outputs, "Saved messages has no profile")
        chat.onMoreClicked()
        val chatMenu = assertIs<ChatComponent.Menu.Chat>(chat.menuSlot.value.child?.instance).component
        assertEquals(listOf(ChatMenuComponent.ChatMenuItem.Search), chatMenu.model.value.items)
        chatMenu.onDismissed()

        chat.onMessageClicked(MessageKey("b"))
        val menu = chat.messageMenu().model.value
        assertEquals(
            listOf(
                MessageMenuComponent.MessageAction.Reply,
                MessageMenuComponent.MessageAction.Copy,
                MessageMenuComponent.MessageAction.SelectText,
                MessageMenuComponent.MessageAction.Forward,
                MessageMenuComponent.MessageAction.Edit,
                MessageMenuComponent.MessageAction.Select,
                MessageMenuComponent.MessageAction.Delete,
            ),
            menu.actions,
        )
        assertTrue(menu.reactions.isNotEmpty() && menu.moreReactions)
        chat.onReactionClicked(MessageKey("b"), "👍")
        assertEquals(listOf(MessageKey("b") to listOf("👍")), reacted)

        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Delete)
        val dialog = chat.deleteDialog()
        assertFalse(dialog.model.value.forEveryoneOffered, "nothing in Saved messages was ever sent")
        dialog.onDeleteClicked()
        assertEquals(listOf(listOf(MessageKey("b")) to false), deleted)
    }

    /** A forwarded copy is not yours: the reply names its author, not "You". */
    @Test
    fun aReplyInSavedMessagesNamesTheAuthorOfAForwardedCopy() {
        savedChat = true
        val chat = chat()

        chat.onMessageSwiped(MessageKey("a"))
        val copy = chat.model.value.composer.reply
        assertEquals("3F2A" to false, copy?.from to copy?.mine)

        chat.onMessageSwiped(MessageKey("b"))
        val note = chat.model.value.composer.reply
        assertEquals(null to true, note?.from to note?.mine)
    }

    /** ADR-052 amendment 1: the same recorder and player as in a private chat; nothing waits in the Outbox. */
    @Test
    fun savedMessagesRecordsKeepsAndPlaysAVoiceNote() {
        savedChat = true
        voiceIn = true
        val chat = chat()
        val notices = noticesOf(chat)
        assertEquals(ChatComponent.Voice.Available, chat.model.value.composer.voice)
        assertFalse(chat.model.value.composer.toOutbox)

        chat.onMessageSwiped(MessageKey("b"))
        chat.onMicPressed()
        assertNotNull(chat.recorderSlot.value.child)
        recorderOutput!!(VoiceRecorderComponent.Output.Sent("0:04", emptyList(), "draft-x"))

        assertNull(chat.recorderSlot.value.child)
        assertEquals<List<MessageKey?>>(listOf(MessageKey("b")), voicesSent.map { it.second })
        assertEquals(4_000, voicesSent.single().first.durationMs)
        assertNull(chat.model.value.composer.reply)
        assertEquals(emptyList(), notices)

        chat.onVoiceClicked(MessageKey("v"))
        assertEquals(1, player.started.size)
        assertEquals(true, chat.voiceBody("v").playing)
        assertNull(chat.voiceBody("v").arrival, "your own note is whole at once")
        chat.onVoiceClicked(MessageKey("v"))
        assertEquals(false, chat.voiceBody("v").playing)
    }

    @Test
    fun aVoiceNoteThatSavedMessagesDidNotStoreIsSaid() {
        savedChat = true
        voiceResult = SendResult.Invalid
        val chat = chat()
        val notices = noticesOf(chat)

        chat.onMicPressed()
        recorderOutput!!(VoiceRecorderComponent.Output.Sent("0:04", emptyList(), "draft-x"))

        assertEquals(1, voicesSent.size)
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.VoiceSendFailed), notices)
    }

    private fun ChatComponent.voiceBody(key: String): ChatComponent.Body.Voice = assertIs(
        model.value.items.filterIsInstance<ChatComponent.Item.Message>().single { it.key == MessageKey(key) }.body,
    )

    private fun ChatComponent.authorMenu() = assertIs<ChatComponent.Menu.Author>(menuSlot.value.child?.instance)

    /** ADR-044 §12: what ADR-046 or ADR-011 closes stays closed, also when a screen asks for it. */
    @Test
    fun theLiveAreaDoesNothingThatItsCapabilitiesForbid() {
        liveChat = true
        val chat = chat()
        val key = MessageKey("b")

        val model = chat.model.value
        assertEquals(12, model.inArea)
        assertFalse(model.hasMenu || model.canSelect || model.typing || model.composer.canAttach || model.composer.toOutbox)
        assertEquals(ChatComponent.Voice.None, model.composer.voice)

        chat.onTitleClicked()
        chat.onMoreClicked()
        chat.onMessageLongPressed(key)
        chat.onReactionClicked(key, "👍")
        chat.onMoreReactionsClicked(key)
        chat.onPhotosPicked(listOf(PickedPhoto { true }))
        assertNull(chat.pageSlot.value.child, "no photos in the Live area")
        chat.onAttachClicked(Item.entries)
        assertNull(chat.panelSlot.value.child, "nor the section for them")
        chat.onMicPressed()
        chat.onMicClicked()
        assertNull(chat.recorderSlot.value.child, "no voice notes in the Live area")
        chat.type("typing")
        assertNull(chat.menuSlot.value.child)
        assertNull(chat.model.value.selection)

        for (action in MessageMenuComponent.MessageAction.entries - MessageMenuComponent.MessageAction.Copy - MessageMenuComponent.MessageAction.SelectText - MessageMenuComponent.MessageAction.Reply) {
            chat.onMessageClicked(key)
            chat.messageMenu().onActionClicked(action)
        }
        chat.onMessageClicked(key)
        chat.messageMenu().onMoreReactionsClicked()
        chat.messageMenu().onReactionClicked(QuickReaction.ThumbsUp)
        chat.messageMenu().onDismissed()

        assertNull(chat.sheetSlot.value.child)
        assertNull(chat.dialogSlot.value.child)
        assertNull(chat.model.value.selection)
        assertEquals(emptyList(), reacted)
        assertEquals(emptyList(), deleted)
        assertFalse(true in typingSent, "typing is not sent to an area")
        assertEquals(emptyList(), outputs)
    }

    /** The menu's snapshot can be older than the header: what it offers is checked again. */
    @Test
    fun forwardAndDeleteOfAnOpenMenuDoNothingOnceTheChatForbidsThem() {
        val private = ChatHeader(ChatId(1), ChatKind.Private("3F2A"), nearby = true)
        val header = MutableStateFlow<ChatHeader?>(private)
        headerLate = header
        val chat = chat()

        fun chosen(action: MessageMenuComponent.MessageAction, kind: ChatKind) {
            header.value = private
            chat.onMessageClicked(MessageKey("b"))
            header.value = private.copy(kind = kind)
            chat.messageMenu().onActionClicked(action)
        }

        chosen(MessageMenuComponent.MessageAction.Forward, ChatKind.Live)
        assertNull(chat.sheetSlot.value.child)
        chosen(MessageMenuComponent.MessageAction.Delete, ChatKind.Live)
        assertNull(chat.dialogSlot.value.child)

        chosen(MessageMenuComponent.MessageAction.Forward, private.kind)
        assertIs<ChatComponent.Sheet.Forward>(chat.sheetSlot.value.child?.instance)
        chosen(MessageMenuComponent.MessageAction.Delete, private.kind)
        chat.deleteDialog()
    }

    /** The capability decides, not that the message has an author. */
    @Test
    fun aChatThatShowsNoAuthorsHasNoAuthorMenu() {
        liveChat = true
        headerLate = MutableStateFlow(ChatHeader(ChatId(1), ChatKind.Private("3F2A"), nearby = true))
        val chat = chat()

        chat.onAuthorClicked(MessageKey("a"))
        assertNull(chat.menuSlot.value.child)
    }

    /** No request and no "You can add 0 reactions" either. */
    @Test
    fun aReactionChipInTheLiveAreaDoesNothing() {
        liveChat = true
        val chat = chat()
        val notices = noticesOf(chat)

        chat.onReactionClicked(MessageKey("a"), "👍")

        assertEquals(emptyList(), reacted)
        assertEquals(emptyList(), notices)
    }

    @Test
    fun theLiveMenuHasReplyCopyAndBlock() {
        liveChat = true
        val chat = chat()

        chat.onMessageClicked(MessageKey("a"))
        val menu = chat.messageMenu()
        assertEquals(listOf(MessageMenuComponent.MessageAction.Reply, MessageMenuComponent.MessageAction.Copy, MessageMenuComponent.MessageAction.SelectText, MessageMenuComponent.MessageAction.Block), menu.model.value.actions)
        assertTrue(menu.model.value.reactions.isEmpty())
        menu.onActionClicked(MessageMenuComponent.MessageAction.Reply)
        assertEquals(PeerName("Alex", "371C"), chat.model.value.composer.reply?.author)

        chat.onMessageSwiped(MessageKey("b"))
        assertEquals(true, chat.model.value.composer.reply?.mine)
    }

    @Test
    fun aTapOnAnAuthorOffersThePrivateChat() {
        liveChat = true
        val chat = chat()

        chat.onAuthorClicked(MessageKey("a"))
        val menu = chat.authorMenu()
        assertEquals(MessageKey("a") to PeerName("Alex", "371C"), menu.message to menu.component.model.value.name)
        menu.component.onMessagePrivatelyClicked()

        assertNull(chat.menuSlot.value.child)
        assertEquals(listOf(alex.id), askedPrivate)
        assertEquals(listOf<ChatComponent.Output>(ChatComponent.Output.OpenChat(ChatId(7))), outputs)
    }

    @Test
    fun withoutAPrivateChatTheMenuClosesAndANoticeSaysSo() {
        liveChat = true
        privateChat = null
        val chat = chat()
        val notices = noticesOf(chat)

        chat.onAuthorClicked(MessageKey("a"))
        chat.authorMenu().component.onMessagePrivatelyClicked()

        assertNull(chat.menuSlot.value.child)
        assertEquals(emptyList(), outputs)
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.NoPrivateChat), notices)
    }

    /** "Clear on leave" or the 1-day rule: the menu has no row to be drawn at, so Back must not go to it. */
    @Test
    fun theAuthorMenuClosesWithItsMessage() {
        liveChat = true
        val first = ChatMessage(MessageKey("a"), "Is the water point open?", mine = false, status = null, at = at, author = alex)
        val lines = MutableStateFlow<List<ChatEntry>>(listOf(first, first.copy(key = MessageKey("c"))))
        liveLines = lines
        val chat = chat()
        chat.onAuthorClicked(MessageKey("a"))

        lines.value = listOf(first)
        chat.authorMenu()
        lines.value = emptyList()
        assertNull(chat.menuSlot.value.child)
    }

    @Test
    fun aRestoredAuthorMenuWaitsForTheMessagesAndClosesWithoutItsOwn() {
        liveChat = true
        val state = StateKeeperDispatcher()
        chat(DefaultComponentContext(lifecycle, state, InstanceKeeperDispatcher(), BackDispatcher())).onAuthorClicked(MessageKey("a"))
        val lines = MutableSharedFlow<List<ChatEntry>>(extraBufferCapacity = 1)
        liveLines = lines

        val again = chat(DefaultComponentContext(lifecycle, StateKeeperDispatcher(state.save()), InstanceKeeperDispatcher(), BackDispatcher()))
        again.authorMenu()
        assertTrue(lines.tryEmit(emptyList()))
        assertNull(again.menuSlot.value.child)
    }

    @Test
    fun yourOwnMessageAndAPrivateChatHaveNoAuthorMenu() {
        liveChat = true
        val live = chat()
        live.onAuthorClicked(MessageKey("b"))
        assertNull(live.menuSlot.value.child)

        liveChat = false
        val private = chat(DefaultComponentContext(lifecycle, backHandler = BackDispatcher()))
        private.onAuthorClicked(MessageKey("a"))
        assertNull(private.menuSlot.value.child)
    }

    @Test
    fun theOpenAuthorMenuAndMessageMenuOfTheLiveAreaAreRestored() {
        liveChat = true
        fun reopened(open: (ChatComponent) -> Unit): ChatComponent {
            val state = StateKeeperDispatcher()
            open(chat(DefaultComponentContext(lifecycle, state, InstanceKeeperDispatcher(), BackDispatcher())))
            // The header of the restored chat is not loaded yet.
            headerLate = MutableStateFlow(null)
            val again = chat(DefaultComponentContext(lifecycle, StateKeeperDispatcher(state.save()), InstanceKeeperDispatcher(), BackDispatcher()))
            headerLate = null
            return again
        }

        assertEquals(PeerName("Alex", "371C"), reopened { it.onAuthorClicked(MessageKey("a")) }.authorMenu().component.model.value.name)
        assertEquals(
            listOf(MessageMenuComponent.MessageAction.Reply, MessageMenuComponent.MessageAction.Copy, MessageMenuComponent.MessageAction.SelectText, MessageMenuComponent.MessageAction.Block),
            reopened { it.onMessageClicked(MessageKey("a")) }.messageMenu().model.value.actions,
        )
    }

    @Test
    fun aSheetOpenInAPrivateChatIsRestored() {
        val state = StateKeeperDispatcher()
        val first = chat(DefaultComponentContext(lifecycle, state, InstanceKeeperDispatcher(), BackDispatcher()))
        first.onMessageClicked(MessageKey("b"))
        first.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Forward)

        val again = chat(DefaultComponentContext(lifecycle, StateKeeperDispatcher(state.save()), InstanceKeeperDispatcher(), BackDispatcher()))
        assertIs<ChatComponent.Sheet.Forward>(again.sheetSlot.value.child?.instance)
    }

    @Test
    fun aSendNobodyTookClearsTheFieldAndTheReply() {
        liveChat = true
        sendResult = SendResult.OutOfArea
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onMessageSwiped(MessageKey("a"))
        chat.type("hello")
        chat.onSendClicked()

        val composer = chat.model.value.composer
        assertEquals("" to null, composer.text to composer.reply)
        assertEquals(emptyList(), notices, "the message itself says that it was not sent")
        assertEquals("", chat(DefaultComponentContext(lifecycle, backHandler = BackDispatcher())).model.value.composer.text, "it came back as a draft")
    }

    @Test
    fun aMessageNobodyTookSaysNotSentAndASentOneOnlyItsTime() {
        liveChat = true
        notSent = true
        val items = chat().model.value.items.filterIsInstance<ChatComponent.Item.Message>().associateBy { it.key.value }

        val waiting = items.getValue("n")
        assertEquals(ChatComponent.Note.NotSent to true, waiting.note to waiting.sendAgain)
        assertFalse(waiting.canReply)
        val sent = items.getValue("b")
        assertEquals(null to null, sent.note to sent.status)
        assertFalse(sent.sendAgain)
        assertTrue(sent.canReply)
    }

    @Test
    fun sendAgainWorksFromTheRowAndFromTheMenu() {
        liveChat = true
        notSent = true
        val chat = chat()
        chat.onSendAgainClicked(MessageKey("n"))
        chat.onMessageClicked(MessageKey("n"))
        val menu = chat.messageMenu()
        assertEquals(listOf(MessageMenuComponent.MessageAction.SendAgain, MessageMenuComponent.MessageAction.Copy, MessageMenuComponent.MessageAction.SelectText), menu.model.value.actions)
        menu.onActionClicked(MessageMenuComponent.MessageAction.SendAgain)

        assertNull(chat.menuSlot.value.child)
        assertEquals(listOf(MessageKey("n"), MessageKey("n")), sentAgain)
    }

    @Test
    fun aFailedMessageGoesBackToTheOutboxFromItsMenu() {
        statusOfB = DeliveryStatus.Failed
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))
        val menu = chat.messageMenu()
        assertEquals(MessageMenuComponent.MessageAction.SendAgain, menu.model.value.actions.first())
        assertTrue(MessageMenuComponent.MessageAction.Reply in menu.model.value.actions, "it is in the chat like any other")

        menu.onActionClicked(MessageMenuComponent.MessageAction.SendAgain)

        assertNull(chat.menuSlot.value.child)
        assertEquals(listOf(ChatId(1) to MessageKey("b")), queuedAgain)
        assertEquals(emptyList(), sentAgain, "not the Live area's way")
    }

    @Test
    fun aFailedMessageHasSendAgainUnderItAndTwoQuickTapsAreOneSend() {
        statusOfB = DeliveryStatus.Failed
        againGate = CompletableDeferred()
        val chat = chat()
        val failed = chat.model.value.items.filterIsInstance<ChatComponent.Item.Message>().single { it.key == MessageKey("b") }
        assertEquals(ChatComponent.Note.Failed to true, failed.note to failed.sendAgain)

        chat.onSendAgainClicked(MessageKey("b"))
        chat.onSendAgainClicked(MessageKey("b"))
        assertEquals(listOf(ChatId(1) to MessageKey("b")), queuedAgain)

        againGate?.complete(Unit)
        chat.onMessageLongPressed(MessageKey("b"))
        chat.onSendAgainClicked(MessageKey("b"))
        assertEquals(1, queuedAgain.size, "nothing is sent while messages are selected")
    }

    @Test
    fun aFailedMessageThatCannotBeQueuedSaysSoAndCanBeTriedAgain() {
        statusOfB = DeliveryStatus.Failed
        outboxFails = true
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onSendAgainClicked(MessageKey("b"))
        chat.onSendAgainClicked(MessageKey("b"))

        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.SendAgainFailed, ChatComponent.Notice.SendAgainFailed), notices)
    }

    @Test
    fun aFailedMessagePast30DaysHasNoSendAgainInItsMenuButDelete() {
        statusOfB = DeliveryStatus.Failed
        ageOfB = 31.days
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))
        val actions = chat.messageMenu().model.value.actions

        assertFalse(MessageMenuComponent.MessageAction.SendAgain in actions)
        assertTrue(MessageMenuComponent.MessageAction.Delete in actions)
    }

    @Test
    fun aFailedMessageThatGotTooOldMeanwhileSaysSoAndStays() {
        statusOfB = DeliveryStatus.Failed
        queuedAgainResult = SendAgainResult.TooOld
        val chat = chat()
        val notices = noticesOf(chat)
        val before = chat.model.value
        chat.onSendAgainClicked(MessageKey("b"))

        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.TooOldToSendAgain), notices)
        assertEquals(before, chat.model.value)
    }

    @Test
    fun onlyAFailedMessageHasSendAgainInAPrivateChat() {
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))
        assertFalse(MessageMenuComponent.MessageAction.SendAgain in chat.messageMenu().model.value.actions)

        chat.onSendAgainClicked(MessageKey("b"))
        assertEquals(emptyList(), queuedAgain)
    }

    @Test
    fun sendAgainWithNobodyNearSaysSoAndKeepsTheMessage() {
        liveChat = true
        notSent = true
        againResult = SendResult.OutOfArea
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onSendAgainClicked(MessageKey("n"))

        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.StillNobodyNear), notices)
        assertTrue(chat.model.value.items.any { it is ChatComponent.Item.Message && it.sendAgain })
        chat.onSendAgainClicked(MessageKey("n"))
        assertEquals(2, sentAgain.size, "it can be tried again")
    }

    @Test
    fun twoQuickTapsSendOnce() {
        liveChat = true
        notSent = true
        val gate = CompletableDeferred<Unit>()
        againGate = gate
        val chat = chat()
        val notices = noticesOf(chat)
        chat.onSendAgainClicked(MessageKey("n"))
        chat.onSendAgainClicked(MessageKey("n"))
        assertEquals(1, sentAgain.size)

        // The first one is done, and the list does not know it yet.
        gate.complete(Unit)
        againResult = SendResult.NotAllowed
        chat.onSendAgainClicked(MessageKey("n"))
        assertEquals(emptyList(), notices)
    }

    @Test
    fun onlyAMessageNobodyTookIsSentAgainAndItCannotBeAnswered() {
        liveChat = true
        notSent = true
        val chat = chat()
        chat.onSendAgainClicked(MessageKey("a"))
        chat.onSendAgainClicked(MessageKey("b"))
        assertEquals(emptyList(), sentAgain)

        chat.onMessageSwiped(MessageKey("n"))
        assertNull(chat.model.value.composer.reply)
    }

    @Test
    fun theOpenMenuOfAMessageNobodyTookIsRestored() {
        liveChat = true
        notSent = true
        val state = StateKeeperDispatcher()
        chat(DefaultComponentContext(lifecycle, state, InstanceKeeperDispatcher(), BackDispatcher())).onMessageClicked(MessageKey("n"))

        val again = chat(DefaultComponentContext(lifecycle, StateKeeperDispatcher(state.save()), InstanceKeeperDispatcher(), BackDispatcher()))
        again.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.SendAgain)
        assertEquals(listOf(MessageKey("n")), sentAgain)
    }

    @Test
    fun aRefusedSendKeepsTheTextAndShowsANotice() {
        for (refusal in listOf(SendResult.Invalid, SendResult.NoSuchChat, SendResult.NotAllowed)) {
            sendResult = refusal
            val chat = chat(DefaultComponentContext(lifecycle, backHandler = BackDispatcher()))
            val notices = noticesOf(chat)
            chat.type("hello")
            chat.onSendClicked()
            assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.SendFailed), notices, "$refusal")
            assertEquals("hello", chat.model.value.composer.text)
        }
    }

    @Test
    fun withNobodyNearTheFieldSaysSoAndStaysOn() {
        liveChat = true
        val header = MutableStateFlow<ChatHeader?>(ChatHeader(ChatId(1), ChatKind.Live, nearby = false, inArea = 1))
        headerLate = header
        val chat = chat()
        chat.type("hello")
        header.value = header.value?.copy(inArea = 0)

        val composer = chat.model.value.composer
        assertEquals("hello", composer.text)
        assertTrue(composer.nobodyNear)
        assertTrue(composer.canSend)
    }

    private fun ChatComponent.edit(key: String) {
        onMessageClicked(MessageKey(key))
        messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Edit)
    }

    private fun ChatComponent.offersEdit(key: String): Boolean {
        onMessageClicked(MessageKey(key))
        val offered = MessageMenuComponent.MessageAction.Edit in messageMenu().model.value.actions
        messageMenu().onDismissed()
        return offered
    }

    @Test
    fun theMenuOffersEditForYourOwnTextOf48Hours() {
        val chat = chat()
        assertTrue(chat.offersEdit("b"))
        assertFalse(chat.offersEdit("a"), "the peer's")

        ageOfB = 3.days
        assertFalse(chat(DefaultComponentContext(lifecycle, backHandler = BackDispatcher())).offersEdit("b"))
    }

    @Test
    fun savedMessagesOffersEditAlwaysButNotForACopyOrAVoiceNote() {
        savedChat = true
        voiceIn = true
        clock += 100.days
        val chat = chat()
        assertTrue(chat.offersEdit("b"))
        assertFalse(chat.offersEdit("a"))
        assertFalse(chat.offersEdit("v"))
    }

    @Test
    fun aMenuThatWasOpenPastTheTimeSaysSoAndEditsNothing() {
        val chat = chat()
        val notices = mutableListOf<ChatComponent.Notice>()
        val collecting = chat.notices.onEach { notices += it }.launchIn(TestScope(UnconfinedTestDispatcher()))
        chat.onMessageClicked(MessageKey("b"))
        clock += 3.days
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Edit)

        assertNull(chat.model.value.composer.editing)
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.TooOldToEdit), notices)
        collecting.cancel()
    }

    /** Whatever is over the edit closes first; then the edit, with the draft back; then the chat. */
    @Test
    fun backLeavesTheEditAfterWhatIsOverItAndBeforeTheChat() {
        val chat = chat()
        chat.type("draft")
        chat.edit("b")
        chat.onEmojiPanelClicked()
        chat.onMessageClicked(MessageKey("a"))

        assertTrue(back.back())
        assertNull(chat.menuSlot.value.child)
        assertTrue(back.back())
        assertNull(chat.panelSlot.value.child)
        assertEquals(MessageKey("b"), chat.model.value.composer.editing?.key)
        assertTrue(back.back())
        assertNull(chat.model.value.composer.editing)
        assertEquals("draft", chat.model.value.composer.text)
        assertFalse(back.back())
    }

    @Test
    fun theEmojiPanelTypesIntoTheEditAndTheCursorIsNotTheDrafts() {
        val chat = chat()
        chat.type("draft")
        chat.onCursorChanged(0, 0, edited = null)
        chat.edit("b")
        chat.onEmojiPanelClicked()
        chat.emojiPanel().onEmojiClicked("🔥")
        assertEquals("On my way🔥", chat.model.value.composer.text)

        chat.onSendClicked()
        assertEquals(listOf(MessageKey("b") to "On my way🔥"), edited)
        assertEquals("draft", chat.model.value.composer.text)
    }

    @Test
    fun theSelectionBarEditsItsOneMessageAndNoRecorderOpensOverIt() {
        val chat = chat()
        chat.onMessageLongPressed(MessageKey("b"))
        chat.onSelectionActionClicked(ChatComponent.SelectionAction.Edit)

        assertNull(chat.model.value.selection)
        assertEquals("On my way", chat.model.value.composer.text)
        chat.onMicPressed()
        chat.onMicClicked()
        assertNull(chat.recorderSlot.value.child)

        chat.onEditedMessageClicked()
        assertEquals("b", chat.model.value.place?.item)
        chat.onEditCancelled()
        assertNull(chat.model.value.composer.editing)
    }

    private fun album(mine: Boolean = true, covered: Boolean = false, status: DeliveryStatus = DeliveryStatus.Sent) = listOf("p0", "p1", "p2").mapIndexed { index, key ->
        ChatMessage(
            MessageKey(key), if (index == 0) "Camp" else "", mine = mine, status = status.takeIf { mine }, at = at,
            photo = MessagePhoto(1280, 960, "blur", PhotoState.Complete, partsHere = 1, parts = 1, PhotoAlbum("x", index, count = 3), covered),
        )
    }

    private fun ChatComponent.photos(): ChatComponent.Body.Photos =
        model.value.items.filterIsInstance<ChatComponent.Item.Message>().firstNotNullOf { it.body as? ChatComponent.Body.Photos }

    @Test
    fun aCoveredAlbumGivesNoPictureUntilATapAndIsCoveredAgainInTheNextVisit() = runTest {
        photos = album(mine = false, covered = true)
        val chat = chat()

        assertNull(chat.photo(MessageKey("p1")))
        assertEquals(emptyList(), photosRead)

        chat.onPhotoClicked(MessageKey("p1"))
        assertFalse(chat.photos().covered)
        assertContentEquals(byteArrayOf(7), chat.photo(MessageKey("p0")))

        assertTrue(chat(DefaultComponentContext(LifecycleRegistry(), backHandler = back)).photos().covered)
    }

    @Test
    fun aTapOnAPhotoOpensItInFullSizeOnceItIsUncoveredAndHere() {
        photos = album(mine = false, covered = true).mapIndexed { i, it -> if (i == 2) it.copy(photo = it.photo?.copy(state = PhotoState.Receiving)) else it }
        val chat = chat()

        chat.onPhotoClicked(MessageKey("p1"))
        assertNull(chat.pageSlot.value.child, "the first tap only uncovers")
        chat.onPhotoClicked(MessageKey("p2"))
        assertNull(chat.pageSlot.value.child, "not here yet")
        chat.onPhotoClicked(MessageKey("p1"))
        assertEquals(Triple("p1", 3, setOf("p0", "p1", "p2")), viewed.single())

        assertIs<ChatComponent.Page.Viewer>(chat.pageSlot.value.child?.instance).component.onCloseClicked()
        assertNull(chat.pageSlot.value.child)
    }

    @Test
    fun anAlbumStandsInTheOrderItWasChosenAlsoWhenItsPhotosCameInAnother() {
        photos = album(mine = false).let { (first, second, third) -> listOf(second, third, first) }
        val chat = chat()

        assertEquals(listOf("p0", "p1", "p2"), chat.photos().photos.map { it.key.value })
    }

    @Test
    fun aPhotoThatCannotBeReadIsNull() = runTest {
        photos = album()
        outboxFails = true

        assertNull(chat().photo(MessageKey("p1")))
    }

    @Test
    fun anAlbumIsSelectedAndDeletedAsOne() {
        photos = album()
        val chat = chat()

        chat.onMessageLongPressed(MessageKey("p0"))
        val selection = assertNotNull(chat.model.value.selection)
        assertEquals(3, selection.count)
        assertEquals("Camp", selection.copyText)
        assertTrue(ChatComponent.SelectionAction.Edit in selection.actions, "an album has one caption")
        assertTrue(ChatComponent.SelectionAction.Forward in selection.actions)

        chat.onPhotoClicked(MessageKey("p2"))
        assertNull(chat.model.value.selection)

        chat.onMessageClicked(MessageKey("p0"))
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Delete)
        chat.deleteDialog().onDeleteClicked()
        assertEquals(listOf("p0", "p1", "p2"), deleted.single().first.map { it.value })
    }

    @Test
    fun forwardInTheMenuOfAnAlbumTakesAllItsPhotosButNoCoveredOne() {
        photos = album(mine = false, covered = true)
        val chat = chat()
        chat.onMessageClicked(MessageKey("p0"))
        assertFalse(MessageMenuComponent.MessageAction.Forward in chat.messageMenu().model.value.actions)

        chat.onPhotoClicked(MessageKey("p1"))
        chat.onMessageClicked(MessageKey("p0"))
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Forward)
        assertEquals(3, assertIs<ChatComponent.Sheet.Forward>(chat.sheetSlot.value.child?.instance).component.model.value.count)
    }

    @Test
    fun infoOfAnAlbumIsAboutThePhotoWhoseStatusTheBubbleShows() {
        photos = album().mapIndexed { i, it -> it.copy(status = listOf(DeliveryStatus.Delivered, DeliveryStatus.Read, DeliveryStatus.Failed)[i]) }
        val chat = chat()
        chat.onMessageClicked(MessageKey("p0"))
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Info)

        assertEquals(MessageStatus.Failed, assertIs<ChatComponent.Sheet.Info>(chat.sheetSlot.value.child?.instance).component.model.value.status)
    }

    @Test
    fun theMenuOfAPhotoCopiesItsCaptionOnlyWhenItHasOne() {
        photos = album()
        val chat = chat()
        chat.onMessageClicked(MessageKey("p0"))
        assertEquals(ChatComponent.Body.Photos(emptyList(), "Camp"), chat.messageMenu().model.value.bubble.body)
        assertTrue(MessageMenuComponent.MessageAction.Copy in chat.messageMenu().model.value.actions)
        assertTrue(MessageMenuComponent.MessageAction.Edit in chat.messageMenu().model.value.actions)

        photos = album().drop(1)
        val other = chat(DefaultComponentContext(LifecycleRegistry(), backHandler = back))
        other.onMessageClicked(MessageKey("p1"))
        assertFalse(MessageMenuComponent.MessageAction.Copy in other.messageMenu().model.value.actions)
    }

    @Test
    fun theMenuOfAFileShowsItAndForwardsAndEditsNothing() {
        photos = album().take(1).map { it.copy(photo = null, file = MessageFile("trail-map.pdf", 840_000, FileState.Complete)) }
        val chat = chat()
        chat.onMessageClicked(MessageKey("p0"))
        val menu = chat.messageMenu().model.value

        assertEquals(ChatComponent.Body.File("trail-map.pdf", 840_000, photo = false, transport = null, transfer = null, caption = "Camp"), menu.bubble.body)
        assertTrue(MessageMenuComponent.MessageAction.Copy in menu.actions)
        assertFalse(MessageMenuComponent.MessageAction.Forward in menu.actions)
        assertFalse(MessageMenuComponent.MessageAction.Edit in menu.actions)
    }

    private fun showFile(name: String = "trail-map.pdf", state: FileState = FileState.Complete) {
        photos = album().take(1).map { it.copy(photo = null, mine = false, file = MessageFile(name, 840_000, state)) }
    }

    private val key = MessageKey("p0")

    @Test
    fun aTapOnAFileAsksForItOrOpensItOnce() = runTest(main) {
        showFile(state = FileState.Offered)
        val asked = chat(DefaultComponentContext(LifecycleRegistry(), backHandler = back))
        asked.onFileClicked(key)
        asked.onFileCancelClicked(key)
        assertEquals(listOf("accept p0", "cancel p0"), fileCalls)

        fileCalls.clear()
        showFile()
        val chat = chat()
        val requests = mutableListOf<ChatComponent.FileRequest>()
        backgroundScope.launch { chat.fileRequests.collect { requests += it } }
        chat.onFileClicked(key)
        chat.onFileClicked(key)
        assertEquals(listOf<ChatComponent.FileRequest>(ChatComponent.FileRequest.Open(key, "/cache/trail-map.pdf")), requests, "a second tap opens no second screen")
        testScheduler.advanceTimeBy(1_000)
        chat.onFileClicked(key)
        assertEquals(2, requests.size)

        chat.onMessageLongPressed(key)
        testScheduler.advanceTimeBy(1_000)
        chat.onFileClicked(key)
        assertNull(chat.model.value.selection, "while selecting a tap selects")
        assertEquals(2, requests.size)
    }

    @Test
    fun anInstallerIsSharedAndSavedButNeverOpened() = runTest(main) {
        showFile("Game.apk")
        val chat = chat()
        val requests = mutableListOf<ChatComponent.FileRequest>()
        backgroundScope.launch { chat.fileRequests.collect { requests += it } }
        chat.onFileClicked(key)
        assertEquals(emptyList(), requests)

        chat.onMessageClicked(key)
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Share)
        testScheduler.advanceTimeBy(1_000)
        chat.onMessageClicked(key)
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Save)
        assertEquals(
            listOf(ChatComponent.FileRequest.Share(key, "/cache/trail-map.pdf"), ChatComponent.FileRequest.Save(key, "/cache/trail-map.pdf", "Game.apk")),
            requests,
        )
    }

    @Test
    fun whatBecameOfAFileIsSaid() = runTest(main) {
        showFile()
        val chat = chat()
        val notices = mutableListOf<ChatComponent.Notice>()
        backgroundScope.launch { chat.notices.collect { notices += it } }
        chat.onFileNotOpened(key)
        chat.onFilePlaceChosen(key) { copy -> copy() == "/cache/trail-map.pdf" }
        chat.onFilePlaceChosen(key) { false }
        copyPath = null
        chat.onFileShareClicked(key)
        assertEquals(
            listOf(ChatComponent.Notice.NoAppForFile(key), ChatComponent.Notice.FileSaved, ChatComponent.Notice.FileNotSaved, ChatComponent.Notice.FileUnreadable),
            notices,
        )
    }

    @Test
    fun aPickedFileOpensItsPageAndASentOneUsesTheReplyUp() {
        val chat = chat()
        val first = PickedFile { FileCopy.TooLarge }
        chat.onMessageSwiped(chat.model.value.items.filterIsInstance<ChatComponent.Item.Message>().first().key)
        val reply = chat.model.value.composer.reply?.key
        assertNotNull(reply)
        chat.onAttachClicked(listOf(Item.File))
        chat.onFilePicked(first)
        assertNull(chat.panelSlot.value.child)
        val page = assertIs<ChatComponent.Page.File>(chat.pageSlot.value.child?.instance).component
        chat.onFilePicked { FileCopy.TooLarge }
        assertEquals(listOf<Pair<PickedFile, MessageKey?>>(first to reply), pickedFiles, "an open page keeps its file")

        page.onSendClicked()
        assertNull(chat.pageSlot.value.child)
        assertNull(chat.model.value.composer.reply)
    }

    @Test
    fun theCaptionOfAnAlbumIsEditedOnThePhotoThatHasItAndMayBeEmpty() {
        photos = album()
        val chat = chat()
        chat.edit("p0")
        assertEquals("Camp", chat.model.value.composer.text)
        assertEquals(ChatComponent.Editing(MessageKey("p0"), ChatComponent.Body.Photos(emptyList(), "Camp"), caption = true), chat.model.value.composer.editing)

        chat.type("  ")
        assertTrue(chat.model.value.composer.canSend)
        chat.onSendClicked()
        assertEquals(MessageKey("p0") to "", edited.single())
        assertNull(chat.model.value.composer.editing)
    }

    @Test
    fun aCaptionHasItsOwnLimitAndAPhotoWithoutOneCanGetIt() {
        photos = album().drop(1)
        val chat = chat()
        chat.edit("p1")
        assertTrue(chat.model.value.composer.canSend, "nothing changed: it only ends the edit")

        chat.type("a".repeat(PhotoLimits.MAX_CAPTION_BYTES + 1))
        assertFalse(chat.model.value.composer.canSend)
        assertTrue(assertNotNull(chat.model.value.composer.counter).over)
        chat.type("a".repeat(PhotoLimits.MAX_CAPTION_BYTES))
        chat.onSendClicked()
        assertEquals(MessageKey("p1") to PhotoLimits.MAX_CAPTION_BYTES, edited.single().let { it.first to it.second.length })
    }

    @Test
    fun aTextCannotBeEditedToNothing() {
        val chat = chat()
        chat.edit("b")
        chat.type(" ")
        assertFalse(chat.model.value.composer.canSend)
    }

    @Test
    fun aReactionOnAnAlbumIsTakenBackFromThePhotoThatHasIt() {
        photos = album().map {
            if (it.key.value == "p1") it.copy(reactions = com.yet1other.bit.domain.chat.MessageReactions(emptyList(), listOf("🔥"), emptySet())) else it
        }
        val chat = chat()

        chat.onReactionClicked(MessageKey("p0"), "🔥")

        assertEquals(MessageKey("p1") to emptyList(), reacted.single())
    }

    @Test
    fun sendAgainOnAnAlbumGoesForEveryPhotoThatFailed() {
        photos = album(status = DeliveryStatus.Failed).mapIndexed { index, it -> if (index == 1) it.copy(status = DeliveryStatus.Delivered) else it }

        chat().onSendAgainClicked(MessageKey("p0"))

        assertEquals(listOf("p0", "p2"), queuedAgain.map { it.second.value })
    }

    @Test
    fun noEditStartsUnderTheRecorder() {
        val chat = chat()
        chat.onMessageClicked(MessageKey("b"))
        chat.onMicClicked()
        assertNotNull(chat.recorderSlot.value.child)
        chat.messageMenu().onActionClicked(MessageMenuComponent.MessageAction.Edit)
        assertNull(chat.model.value.composer.editing)
        assertFalse(chat.offersEdit("b"))

        chat.onMessageLongPressed(MessageKey("b"))
        chat.onSelectionActionClicked(ChatComponent.SelectionAction.Edit)
        assertNull(chat.model.value.composer.editing)
    }

    @Test
    fun aLateCursorOfTheEditIsNotTheDrafts() {
        val chat = chat()
        chat.type("draft")
        chat.edit("b")
        chat.onSendClicked()
        chat.onCursorChanged(0, 0, edited = MessageKey("b"))
        chat.onTextChanged("On my way!", edited = MessageKey("b"))
        chat.onEmojiPanelClicked()
        chat.emojiPanel().onEmojiClicked("🔥")
        assertEquals("draft🔥", chat.model.value.composer.text)
    }

    @Test
    fun backWithTheSearchOpenOverAnEditClosesTheSearchFirst() {
        val chat = chat()
        chat.edit("b")
        chat.openSearch()

        assertTrue(back.back())
        assertNull(chat.model.value.search)
        assertEquals(MessageKey("b"), chat.model.value.composer.editing?.key)
        assertTrue(back.back())
        assertNull(chat.model.value.composer.editing)
    }

    /** Send takes the place of the check mark, and the draft may not be finished. */
    @Test
    fun aSecondTapOnTheCheckMarkDoesNotSendTheDraft() {
        val chat = chat()
        chat.type("see y")
        chat.edit("b")
        chat.type("On my way!")
        chat.onSendClicked()
        assertNull(chat.model.value.composer.editing)

        main.scheduler.advanceTimeBy(499)
        chat.onSendClicked()
        assertEquals(emptyList(), textsSent)
        assertEquals("see y", chat.model.value.composer.text)

        main.scheduler.advanceTimeBy(2)
        chat.onSendClicked()
        assertEquals(listOf("see y"), textsSent)
        assertEquals(1, edited.size)
    }

    private fun ChatComponent.photosPage(): PhotosComponent = assertIs<ChatComponent.Page.Photos>(pageSlot.value.child?.instance).component

    @Test
    fun pickedPhotosOpenAPageThatSendsThemAsTheReply() {
        val chat = chat()
        assertTrue(chat.model.value.composer.canAttach)
        chat.type("draft")
        chat.onMessageSwiped(MessageKey("a"))
        chat.onPhotosPicked(listOf(PickedPhoto { true }))
        chat.photosPage().onSendClicked()

        assertEquals(listOf<MessageKey?>(MessageKey("a")), photosSent)
        assertNull(chat.pageSlot.value.child)
        assertNull(chat.model.value.composer.reply)
        assertEquals("draft", chat.model.value.composer.text)
        assertEquals(HistoryPlace.Newest, history.moves.last())
    }

    @Test
    fun theReplyIsUsedUpAlsoWhenBackIsPressedWhileThePhotosAreSent() {
        photosGate = CompletableDeferred()
        val chat = chat()
        chat.onMessageSwiped(MessageKey("a"))
        chat.onPhotosPicked(listOf(PickedPhoto { true }))
        chat.photosPage().onSendClicked()
        back.back()
        chat.photosPage().onCloseClicked()
        chat.photosPage()

        photosGate!!.complete(Unit)
        assertNull(chat.pageSlot.value.child)
        assertNull(chat.model.value.composer.reply)
    }

    @Test
    fun aCancelledPickerOpensNothingAndBackClosesThePageBeforeAnythingUnderIt() {
        val chat = chat()
        chat.onPhotosPicked(emptyList())
        assertNull(chat.pageSlot.value.child)

        chat.openSearch()
        chat.onPhotosPicked(listOf(PickedPhoto { true }))
        chat.photosPage()
        assertTrue(back.back())
        assertNull(chat.pageSlot.value.child)
        assertNotNull(chat.model.value.search)
        assertEquals(emptyList(), photosSent)
    }

    /** A photo that counts how often it was read and discarded. */
    private class CountedPhoto : PickedPhoto {
        var read = 0
        var discarded = 0
        override suspend fun copyTo(path: String): Boolean {
            read++
            return true
        }
        override fun discard() {
            discarded++
        }
    }

    @Test
    fun photosThatComeBeforeTheHeaderWaitForIt() {
        val header = MutableStateFlow<ChatHeader?>(null).also { headerLate = it }
        val chat = chat()
        val (replaced, photo) = CountedPhoto() to CountedPhoto()
        chat.onPhotosPicked(listOf(replaced))
        chat.onPhotosPicked(listOf(photo))
        assertNull(chat.pageSlot.value.child)
        assertEquals(listOf(0, 1, 0), listOf(replaced.read, replaced.discarded, photo.discarded))

        header.value = privateHeader.value
        chat.photosPage()
        assertEquals(1, photo.read)
        back.back()
        header.value = privateHeader.value.copy(nearby = false)
        assertNull(chat.pageSlot.value.child, "only once")
    }

    @Test
    fun photosAreDiscardedWhenTheChatTurnsOutToTakeNoneOrIsLeftBefore() {
        val header = MutableStateFlow<ChatHeader?>(null).also { headerLate = it }
        val (refused, left) = CountedPhoto() to CountedPhoto()
        val chat = chat()
        chat.onPhotosPicked(listOf(refused))
        header.value = privateHeader.value.copy(kind = ChatKind.Live)
        assertNull(chat.pageSlot.value.child)
        assertEquals(0 to 1, refused.read to refused.discarded)

        header.value = null
        val other = LifecycleRegistry()
        chat(DefaultComponentContext(other, backHandler = back)).onPhotosPicked(listOf(left))
        other.resume()
        other.destroy()
        assertEquals(0 to 1, left.read to left.discarded)
    }

    @Test
    fun aFileThatComesBeforeTheChatIsReadWaitsForItAndTheLiveAreaTakesNone() {
        val header = MutableStateFlow<ChatHeader?>(null).also { headerLate = it }
        val chat = chat()
        val last = PickedFile { FileCopy.TooLarge }
        chat.onFilePicked { FileCopy.TooLarge }
        chat.onFilePicked(last)
        assertNull(chat.pageSlot.value.child)
        header.value = privateHeader.value
        assertIs<ChatComponent.Page.File>(chat.pageSlot.value.child?.instance)
        assertEquals(listOf(last), pickedFiles.map { it.first })

        header.value = ChatHeader(ChatId(1), ChatKind.Live, nearby = true)
        val live = chat(DefaultComponentContext(LifecycleRegistry(), backHandler = back))
        live.onFilePicked(last)
        assertNull(live.pageSlot.value.child)
    }

    @Test
    fun anOpenPageKeepsItsPhotosAndTheNewOnesAreDiscarded() {
        val chat = chat()
        chat.onPhotosPicked(listOf(CountedPhoto()))
        val page = chat.photosPage()
        page.onCaptionChanged("Camp")
        val second = CountedPhoto()
        chat.onPhotosPicked(listOf(second))

        assertEquals("Camp", chat.photosPage().model.value.caption)
        assertEquals(0 to 1, second.read to second.discarded)
    }

    @Test
    fun nothingIsAttachedToAnEdit() {
        val chat = chat()
        chat.edit("b")
        assertFalse(chat.model.value.composer.canAttach)
        val photo = CountedPhoto()
        chat.onPhotosPicked(listOf(photo))
        assertEquals(0 to 1, photo.read to photo.discarded)
        chat.onAttachClicked(Item.entries)
        assertNull(chat.pageSlot.value.child)
        assertNull(chat.panelSlot.value.child)
    }

    private fun ChatComponent.attachPanel() = assertIs<ChatComponent.Panel.Attach>(panelSlot.value.child?.instance).component

    @Test
    fun theAttachSectionHasWhatThePhoneHasAndTheButtonTheFieldBackAndEscapeCloseIt() {
        val chat = chat()
        chat.type("draft")
        chat.onMessageSwiped(MessageKey("a"))
        listOf({ chat.onAttachClicked(Item.entries) }, { chat.onComposerFocused() }, { back.back() }, { chat.attachPanel().onCloseClicked() })
            .forEach { close ->
                chat.onAttachClicked(listOf(Item.Photos, Item.Camera))
                assertEquals(listOf(Item.Photos, Item.Camera), chat.attachPanel().model.value.items)
                close()
                assertNull(chat.panelSlot.value.child)
            }

        chat.onAttachClicked(listOf(Item.Photos, Item.Camera))
        chat.attachPanel().onItemsChanged(Item.entries)
        assertEquals(Item.entries, chat.attachPanel().model.value.items)
        assertEquals("draft", chat.model.value.composer.text)
        assertNotNull(chat.model.value.composer.reply)
        assertTrue(outputs.isEmpty())
    }

    @Test
    fun theAttachAndTheEmojiSectionReplaceEachOther() {
        val chat = chat()
        chat.onEmojiPanelClicked()
        chat.onAttachClicked(Item.entries)
        chat.attachPanel()
        chat.onEmojiPanelClicked()
        chat.emojiPanel()
        chat.onEmojiPanelClicked()
        assertNull(chat.panelSlot.value.child)
    }

    @Test
    fun theAttachSectionStaysAfterACancelledPickerAndClosesWhenAPhotoCame() {
        val chat = chat()
        chat.onAttachClicked(Item.entries)
        chat.onPhotosPicked(emptyList())
        chat.onCameraUnavailable()
        chat.attachPanel()

        chat.onPhotosPicked(listOf(PickedPhoto { true }))
        chat.photosPage()
        assertNull(chat.panelSlot.value.child)
    }

    @Test
    fun theAttachSectionClosesForTheRecorderAnEditAndASelection() {
        val chat = chat()
        chat.onAttachClicked(Item.entries)
        chat.edit("b")
        assertNull(chat.panelSlot.value.child)
        chat.onEditCancelled()

        chat.onAttachClicked(Item.entries)
        chat.onMessageLongPressed(MessageKey("a"))
        assertNull(chat.panelSlot.value.child)
        chat.onAttachClicked(Item.entries)
        assertNull(chat.panelSlot.value.child, "the bar's actions only")
        chat.onSelectionCancelled()

        chat.onAttachClicked(Item.entries)
        chat.onMicClicked()
        assertNull(chat.panelSlot.value.child)
    }

    @Test
    fun theAttachSectionClosesWhenTheChatMayNotAttachAnyMore() {
        val header = MutableStateFlow<ChatHeader?>(ChatHeader(ChatId(1), ChatKind.Private("3F2A"), nearby = true))
        headerLate = header
        val chat = chat()
        chat.onAttachClicked(Item.entries)
        chat.attachPanel()

        header.value = ChatHeader(ChatId(1), ChatKind.Live, nearby = true)
        assertNull(chat.panelSlot.value.child)
    }

    @Test
    fun aCameraThatDoesNotOpenIsSaid() {
        val chat = chat()
        val notices = mutableListOf<ChatComponent.Notice>()
        chat.notices.onEach { notices += it }.launchIn(TestScope(UnconfinedTestDispatcher()))
        chat.onCameraUnavailable()
        assertEquals(listOf<ChatComponent.Notice>(ChatComponent.Notice.CameraUnavailable), notices)
    }
}

/** Into the text that the composer has now. */
private fun ChatComponent.type(text: String) = onTextChanged(text, model.value.composer.editing?.key)
