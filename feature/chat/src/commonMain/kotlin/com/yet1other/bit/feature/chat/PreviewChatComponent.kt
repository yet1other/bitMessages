package com.yet1other.bit.feature.chat

import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.backhandler.BackDispatcher
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.FileState
import com.yet1other.bit.domain.chat.MessageFile
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.MessageReactions
import com.yet1other.bit.domain.chat.MessageText
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.block.PreviewBlockPeerComponent
import com.yet1other.bit.feature.chat.ChatComponent.Arrival
import com.yet1other.bit.feature.chat.ChatComponent.Author
import com.yet1other.bit.feature.chat.ChatComponent.Body
import com.yet1other.bit.feature.chat.ChatComponent.Composer
import com.yet1other.bit.feature.chat.ChatComponent.Dialog
import com.yet1other.bit.feature.chat.ChatComponent.Item
import com.yet1other.bit.feature.chat.ChatComponent.Menu
import com.yet1other.bit.feature.chat.ChatComponent.Model
import com.yet1other.bit.feature.chat.ChatComponent.Note
import com.yet1other.bit.feature.chat.ChatComponent.Notice
import com.yet1other.bit.feature.chat.ChatComponent.Output
import com.yet1other.bit.feature.chat.ChatComponent.Page
import com.yet1other.bit.feature.chat.ChatComponent.Panel
import com.yet1other.bit.feature.chat.ChatComponent.Peer
import com.yet1other.bit.feature.chat.ChatComponent.Photo
import com.yet1other.bit.feature.chat.ChatComponent.Quote
import com.yet1other.bit.feature.chat.ChatComponent.Reach
import com.yet1other.bit.feature.chat.ChatComponent.Selection
import com.yet1other.bit.feature.chat.ChatComponent.SelectionAction
import com.yet1other.bit.feature.chat.ChatComponent.Sheet
import com.yet1other.bit.feature.chat.ChatComponent.SystemEvent
import com.yet1other.bit.feature.chat.ChatComponent.Transfer
import com.yet1other.bit.feature.chat.ChatComponent.Transport
import com.yet1other.bit.feature.chat.ChatComponent.Voice
import com.yet1other.bit.feature.chat.dialog.delete.DeleteMessagesComponent
import com.yet1other.bit.feature.chat.dialog.delete.PreviewDeleteMessagesComponent
import com.yet1other.bit.feature.chat.emoji.EmojiText
import com.yet1other.bit.feature.chat.files.FilePlace
import com.yet1other.bit.feature.chat.mapper.counterOf
import com.yet1other.bit.feature.chat.mapper.fileBody
import com.yet1other.bit.feature.chat.mapper.firstLineOf
import com.yet1other.bit.feature.chat.mapper.hasMenu
import com.yet1other.bit.feature.chat.mapper.joinRuns
import com.yet1other.bit.feature.chat.mapper.reactionsOf
import com.yet1other.bit.feature.chat.menu.author.AuthorMenuComponent
import com.yet1other.bit.feature.chat.menu.author.PreviewAuthorMenuComponent
import com.yet1other.bit.feature.chat.menu.chat.ChatMenuComponent
import com.yet1other.bit.feature.chat.menu.chat.PreviewChatMenuComponent
import com.yet1other.bit.feature.chat.menu.link.LinkMenuComponent
import com.yet1other.bit.feature.chat.menu.link.PreviewLinkMenuComponent
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent
import com.yet1other.bit.feature.chat.menu.message.PreviewMessageMenuComponent
import com.yet1other.bit.feature.chat.panel.attach.AttachPanelComponent
import com.yet1other.bit.feature.chat.panel.attach.PreviewAttachPanelComponent
import com.yet1other.bit.feature.chat.panel.emoji.EmojiPanelComponent
import com.yet1other.bit.feature.chat.panel.emoji.PreviewEmojiPanelComponent
import com.yet1other.bit.feature.chat.photos.PickedPhoto
import com.yet1other.bit.feature.chat.photos.PreviewPhotosComponent
import com.yet1other.bit.feature.chat.sendfile.PickedFile
import com.yet1other.bit.feature.chat.sendfile.PreviewSendFileComponent
import com.yet1other.bit.feature.chat.sheet.attach.AttachComponent
import com.yet1other.bit.feature.chat.sheet.attach.PreviewAttachComponent
import com.yet1other.bit.feature.chat.sheet.emoji.EmojiPickerComponent
import com.yet1other.bit.feature.chat.sheet.emoji.PreviewEmojiPickerComponent
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent
import com.yet1other.bit.feature.chat.sheet.forward.PreviewForwardComponent
import com.yet1other.bit.feature.chat.sheet.info.MessageInfoComponent
import com.yet1other.bit.feature.chat.sheet.info.PreviewMessageInfoComponent
import com.yet1other.bit.feature.chat.sheet.reactions.PreviewReactionsComponent
import com.yet1other.bit.feature.chat.sheet.reactions.ReactionsComponent
import com.yet1other.bit.feature.chat.sheet.text.PreviewSelectTextComponent
import com.yet1other.bit.feature.chat.store.Greeting
import com.yet1other.bit.feature.chat.voice.PreviewVoiceRecorderComponent
import com.yet1other.bit.feature.chat.voice.VoiceRecorderComponent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.time.Instant

/**
 * For Compose previews and UI tests: the chat with Sam K. from Chat.dc.html. [state] picks a frame of the Chat,
 * Chat-states, Msgact, Reactions, Composer, Limits, Album and Voice-recorder boards; [overlay] opens a menu, sheet,
 * dialog or the recorder over it. Every intent works as in the design: menus and sheets open as Preview children,
 * reactions toggle, Send adds a message, selection, reply, delete and block change the list.
 */
class PreviewChatComponent(
    state: State = State.Normal,
    overlay: Overlay? = null,
    private val onOutput: (Output) -> Unit = {},
) : ChatComponent {

    /** The design's frames. */
    enum class State {
        Normal, Empty, NoPeers, OutOfRange, Error, Typing, TypingLong,

        /** 3 784 B typed: "312 left". */
        LimitNear,

        /** 4 120 B typed: "−24", Send off. */
        LimitOver,
        Replying,

        /** Your last text is edited. */
        Editing,

        /** Your last text says "edited". */
        Edited, ReplySent, QuoteJump, Reactions, ReactionPending, ReactionsMany, Unread, Select, Blocked, Muted,

        /** Search in the chat for "the": 4 matches, the newest current. */
        Search,

        /** The mic is on with a received and a playing voice message. */
        Voice,
        /** A file in each of its states: those of the peer, and yours. */
        FilesOfPeer, FilesOfYours,
        Albums, AlbumTiles, AlbumQueued, QueuedMedia, MediaTransfer, MediaPaused,

        /** Saved messages (C16): your note, a forwarded copy and a reply to it. */
        Saved, SavedEmpty,

        /** The Live area (C5): two people called Alex, a peer without a nickname, a reply, "joined the area". */
        Live, LiveEmpty,

        /** The Live area: a long nickname, one that runs right to left, and none. */
        LiveNames,

        /** Nobody took your last message, and somebody is near again. */
        LiveNotSent,

        /** You left the area: a message that was not sent, and the next one in the field. */
        LiveLeft,
    }

    /** What opens over the frame. */
    enum class Overlay {
        MessageMenu, ReactionMenu, ChatMenu, MessageInfo, EmojiPicker, EmojiSearch, ReactionsSheet,
        AttachFull, AttachPartial, AttachNone, AttachBluetooth, AttachOriginal, Forward, ForwardPhoto,
        DeleteOne, DeleteMany, RecorderHold, RecorderRecording, RecorderLocked, RecorderReview,
        EmojiPanel, AttachPanel,

        /** The Live area: the menu of the first author. */
        AuthorMenu,
    }

    private val kind: ChatKind = kindOf(state)
    private val can = kind.capabilities
    private val inArea: Int? = inAreaOf(state)

    private var entries: List<PreviewEntry> = entriesOf(state)
    private val reach: Reach = reachOf(state)
    private val transport: Transport? = transportOf(state)
    private val noPeers: Boolean = state == State.NoPeers
    private var text: String = textOf(state)
    private var reply: MessageKey? = if (state == State.Replying) BATTERY else null
    private var editing: MessageKey? = null
    private var draft: String = ""
    private var selection: Set<MessageKey> = if (state == State.Select) setOf(BATTERY, MessageKey("5")) else emptySet()
    private var highlighted: MessageKey? = if (state == State.QuoteJump) BATTERY else null
    private var searchQuery: String? = if (state == State.Search) "the" else null
    private var searchCurrent: MessageKey? = searchQuery?.let { searchMatches(it).lastOrNull() }
    private var place: ChatComponent.ListPlace? = null
    private var moves = 0
    private var blocked: Boolean = state == State.Blocked
    private var muted: Boolean = state == State.Muted
    private val voice: Voice = if (state == State.Voice) Voice.Available else Voice.NotAvailable
    private var nextKey = 100
    private var minute = 33

    private val current = MutableValue(modelOf())
    override val model: Value<Model> = current

    private val menus = MutableValue<ChildSlot<Any, Menu>>(ChildSlot())
    override val menuSlot: Value<ChildSlot<*, Menu>> = menus

    private val sheets = MutableValue<ChildSlot<Any, Sheet>>(ChildSlot())
    override val sheetSlot: Value<ChildSlot<*, Sheet>> = sheets

    private val dialogs = MutableValue<ChildSlot<Any, Dialog>>(ChildSlot())
    override val dialogSlot: Value<ChildSlot<*, Dialog>> = dialogs

    private val recorder = MutableValue<ChildSlot<Any, VoiceRecorderComponent>>(ChildSlot())
    override val recorderSlot: Value<ChildSlot<*, VoiceRecorderComponent>> = recorder

    private val panels = MutableValue<ChildSlot<Any, Panel>>(ChildSlot())
    override val panelSlot: Value<ChildSlot<*, Panel>> = panels

    private val pages = MutableValue<ChildSlot<Any, Page>>(ChildSlot())
    override val pageSlot: Value<ChildSlot<*, Page>> = pages

    override val backHandler: BackDispatcher = BackDispatcher()

    private val noticeEvents = MutableSharedFlow<Notice>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val notices: Flow<Notice> = noticeEvents

    init {
        if (state == State.Editing) edit(MessageKey("5"))
        when (overlay) {
            null -> Unit
            Overlay.MessageMenu -> onMessageClicked(BATTERY)
            Overlay.ReactionMenu -> {
                updateMessage(BATTERY) { it.copy(mineRx = listOf(QuickReaction.FoldedHands.emoji)) }
                onMessageClicked(BATTERY)
            }
            Overlay.ChatMenu -> onMoreClicked()
            Overlay.MessageInfo -> openInfo(MessageKey("2"))
            Overlay.EmojiPicker -> openEmojiPicker(BATTERY, query = "")
            Overlay.EmojiSearch -> openEmojiPicker(BATTERY, query = "fire")
            Overlay.ReactionsSheet -> onMoreReactionsClicked(BATTERY)
            Overlay.AttachFull -> openAttach(PreviewAttachComponent.Mode.Full)
            Overlay.AttachPartial -> openAttach(PreviewAttachComponent.Mode.Partial)
            Overlay.AttachNone -> openAttach(PreviewAttachComponent.Mode.None)
            Overlay.AttachBluetooth -> openAttach(PreviewAttachComponent.Mode.BluetoothOnly)
            Overlay.AttachOriginal -> openAttach(PreviewAttachComponent.Mode.Original)
            Overlay.Forward -> openForward(listOf(BATTERY), photo = false)
            Overlay.ForwardPhoto -> openForward(listOf(BATTERY), photo = true)
            Overlay.DeleteOne -> openDelete(listOf(BATTERY))
            Overlay.DeleteMany -> openDelete(listOf(BATTERY, MessageKey("5")))
            Overlay.RecorderHold -> openRecorder(VoiceRecorderComponent.Phase.Holding)
            Overlay.RecorderRecording -> openRecorder(VoiceRecorderComponent.Phase.Recording)
            Overlay.RecorderLocked -> openRecorder(VoiceRecorderComponent.Phase.Locked)
            Overlay.RecorderReview -> openRecorder(VoiceRecorderComponent.Phase.Review)
            Overlay.EmojiPanel -> onEmojiPanelClicked()
            Overlay.AttachPanel -> onAttachClicked(AttachPanelComponent.Item.entries)
            Overlay.AuthorMenu -> onAuthorClicked(entries.firstNotNullOf { (it as? PreviewEntry.Message)?.takeIf { m -> m.author != null }?.key })
        }
    }

    override fun onBackClicked() = onOutput(Output.Back)

    override fun onListPlaced(move: Int) {
        if (place?.move != move) return
        place = null
        render()
    }

    override fun onRowsShown(oldest: String, newest: String) = Unit

    override fun onListStands(item: String?, below: Int) = Unit

    override fun onDownClicked() {
        goTo(null)
        render()
    }

    private fun goTo(key: MessageKey?) {
        place = ChatComponent.ListPlace(++moves, key?.value)
    }

    override fun onTitleClicked() {
        if (can.hasProfile) onOutput(Output.OpenProfile(CHAT))
    }

    override fun onMoreClicked() {
        if (!can.hasMenu) return
        menus.value = previewSlot(Menu.Chat(PreviewChatMenuComponent(muted = muted, searchOnly = !can.hasProfile, blocked = blocked, onOutput = ::onChatMenuOutput)))
    }

    override fun onMessageClicked(key: MessageKey) {
        if (selection.isNotEmpty()) return toggleSelection(key)
        val message = messageOf(key) ?: return
        val menu = PreviewMessageMenuComponent(
            bubble = MessageMenuComponent.Bubble(message.body, message.time, message.mine),
            mine = message.mineRx.mapNotNull { QuickReaction.of(it) }.toSet(),
            reactions = can.canReact,
            actions = MessageMenuComponent.MessageAction.entries.filter { action ->
                when (action) {
                    MessageMenuComponent.MessageAction.SendAgain -> message.note == Note.NotSent
                    MessageMenuComponent.MessageAction.Reply -> can.canReply && message.note != Note.NotSent
                    MessageMenuComponent.MessageAction.Copy -> message.body.words != null
                    MessageMenuComponent.MessageAction.SelectText -> message.body.words != null
                    MessageMenuComponent.MessageAction.Forward -> can.canForward
                    MessageMenuComponent.MessageAction.Share, MessageMenuComponent.MessageAction.Save -> (message.body as? Body.File)?.state == FileState.Complete
                    MessageMenuComponent.MessageAction.Edit -> can.canEdit && message.mine && message.body is Body.Text
                    MessageMenuComponent.MessageAction.Info -> can.hasDeliveryInfo
                    MessageMenuComponent.MessageAction.Select -> can.canSelect
                    MessageMenuComponent.MessageAction.Delete -> can.canDeleteMessages
                    MessageMenuComponent.MessageAction.Block -> message.author != null
                }
            },
            author = message.author?.name,
            onOutput = { onMessageMenuOutput(key, it) },
        )
        menus.value = previewSlot(Menu.Message(menu))
    }

    override fun onMessageLongPressed(key: MessageKey) {
        if (can.canSelect) toggleSelection(key)
    }

    override fun onAuthorClicked(key: MessageKey) {
        val author = messageOf(key)?.author ?: return
        val menu = PreviewAuthorMenuComponent(author.name) { output ->
            closeMenu()
            when (output) {
                AuthorMenuComponent.Output.MessagePrivately -> onOutput(Output.OpenChat(CHAT))
                AuthorMenuComponent.Output.Block -> openBlock(author.name) { noticeEvents.tryEmit(Notice.Blocked(author.id, author.name)) }
                AuthorMenuComponent.Output.Dismissed -> Unit
            }
        }
        menus.value = previewSlot(Menu.Author(key, menu))
    }

    override fun onLinkLongPressed(key: MessageKey, text: String, url: String) {
        if (selection.isNotEmpty()) return
        val menu = PreviewLinkMenuComponent(LinkMenuComponent.Model(text, url)) { output ->
            closeMenu()
            if (output == LinkMenuComponent.Output.Copied) noticeEvents.tryEmit(Notice.Copied)
        }
        menus.value = previewSlot(Menu.Link(key, menu))
    }

    override fun onMessageSwiped(key: MessageKey) {
        if (blocked || messageOf(key)?.let { it.note != Note.NotSent } != true) return
        reply = key
        render()
    }

    override fun onQuoteClicked(key: MessageKey) {
        highlighted = messageOf(key)?.quote ?: return
        goTo(highlighted)
        render()
    }

    override fun onReactionClicked(key: MessageKey, emoji: String) = toggleReaction(key, emoji)

    override fun onMoreReactionsClicked(key: MessageKey) {
        val message = messageOf(key) ?: return
        val sheet = PreviewReactionsComponent(
            mine = message.mineRx,
            peer = message.peerRx,
            body = message.body,
            onOutput = { output ->
                when (output) {
                    ReactionsComponent.Output.Dismissed -> closeSheet()
                    is ReactionsComponent.Output.Removed -> toggleReaction(key, output.emoji)
                    ReactionsComponent.Output.AddReaction -> openEmojiPicker(key, query = "")
                }
            },
        )
        sheets.value = previewSlot(Sheet.Reactions(sheet))
    }

    override fun onSendAgainClicked(key: MessageKey) =
        if (inArea == 0) {
            noticeEvents.tryEmit(Notice.StillNobodyNear)
            Unit
        } else {
            updateMessage(key) { it.copy(status = MessageStatus.Sending.takeIf { can.hasDeliveryInfo }, note = null, sendAgain = false) }
        }

    /** The preview does not play; the circle does nothing. */
    override fun onVoiceClicked(key: MessageKey) = Unit

    /** [key] is a photo's; its message shows. */
    override fun onPhotoClicked(key: MessageKey) {
        val message = entries.filterIsInstance<PreviewEntry.Message>().firstOrNull { entry -> (entry.body as? Body.Photos)?.photos?.any { it.key == key } == true }
        val body = message?.body as? Body.Photos ?: return
        if (body.covered) updateMessage(message.key) { it.copy(body = body.copy(covered = false)) }
        render()
    }

    override suspend fun photo(key: MessageKey): ByteArray? = null

    override val fileRequests: Flow<ChatComponent.FileRequest> = emptyFlow()

    /** Nothing is on the way in the preview. */
    override fun onFileClicked(key: MessageKey) = Unit

    override fun onFileCancelClicked(key: MessageKey) = Unit

    override fun onFileNotOpened(key: MessageKey) {
        noticeEvents.tryEmit(Notice.NoAppForFile(key))
    }

    override fun onFileShareClicked(key: MessageKey) = Unit

    override fun onFilePlaceChosen(key: MessageKey, place: FilePlace) = Unit

    override fun onFilePicked(file: PickedFile) {
        panels.value = ChildSlot()
        pages.value = previewSlot(Page.File(PreviewSendFileComponent { pages.value = ChildSlot() }))
    }

    override fun onTextChanged(text: String, edited: MessageKey?) {
        if (edited != editing) return
        this.text = text
        render()
    }

    override fun onCursorChanged(start: Int, end: Int, edited: MessageKey?) = Unit

    override fun onEmojiPanelClicked() {
        if (panels.value.child?.instance is Panel.Emoji) {
            panels.value = ChildSlot()
            return
        }
        val panel = PreviewEmojiPanelComponent { output ->
            text = when (output) {
                is EmojiPanelComponent.Output.Picked -> text + output.emoji
                EmojiPanelComponent.Output.Backspace -> EmojiText.dropLast(text)
            }
            render()
        }
        panels.value = previewSlot(Panel.Emoji(panel))
    }

    override fun onComposerFocused() {
        panels.value = ChildSlot()
    }

    override fun onSendClicked() {
        if (!current.value.composer.canSend) return
        editing?.let { key ->
            val after = text.trim()
            updateMessage(key) { it.copy(body = Body.Text(after, bigEmoji = EmojiText.bigEmoji(after)), edited = true) }
            onEditCancelled()
            return
        }
        val sent = ownMessage(text.trim(), reply)
        entries = entries + sent
        goTo(null)
        text = ""
        reply = null
        render()
    }

    override fun onGreetingClicked() {
        val greeting = current.value.greeting ?: return
        entries = entries + ownMessage(greeting, reply = null)
        render()
    }

    private fun ownMessage(text: String, reply: MessageKey?): PreviewEntry.Message {
        val nobody = inArea == 0
        return PreviewEntry.Message(
            key = MessageKey("p${nextKey++}"),
            mine = true,
            body = Body.Text(text, bigEmoji = EmojiText.bigEmoji(text)),
            time = nextTime(),
            status = when {
                !can.hasDeliveryInfo -> null
                reach is Reach.OutOfRange -> MessageStatus.Queued
                else -> MessageStatus.Sending
            },
            note = when {
                nobody -> Note.NotSent
                can.hasDeliveryInfo && reach is Reach.OutOfRange -> Note.Queued(failsInHours = 48)
                else -> null
            },
            sendAgain = nobody,
            quote = reply,
        )
    }

    override fun onAttachClicked(items: List<AttachPanelComponent.Item>) {
        panels.value = if (panels.value.child?.instance is Panel.Attach) {
            ChildSlot()
        } else {
            previewSlot(Panel.Attach(PreviewAttachPanelComponent(items) { panels.value = ChildSlot() }))
        }
    }

    override fun onCameraUnavailable() {
        noticeEvents.tryEmit(Notice.CameraUnavailable)
    }

    override fun onPhotosPicked(photos: List<PickedPhoto>) {
        if (photos.isEmpty()) return
        pages.value = previewSlot(Page.Photos(PreviewPhotosComponent(onOutput = { pages.value = ChildSlot() })))
    }

    override fun onMicPressed() {
        if (voice == Voice.Available && !blocked) openRecorder(VoiceRecorderComponent.Phase.Holding)
    }

    override fun onMicClicked() {
        if (voice == Voice.Available && !blocked) openRecorder(VoiceRecorderComponent.Phase.Locked)
    }

    override fun onReplyCancelled() {
        reply = null
        render()
    }

    private fun edit(key: MessageKey) {
        val before = (messageOf(key)?.body as? Body.Text)?.text ?: return
        if (editing == null) draft = text
        editing = key
        text = before
        selection = emptySet()
        render()
    }

    override fun onEditCancelled() {
        if (editing == null) return
        editing = null
        text = draft
        render()
    }

    override fun onEditedMessageClicked() {
        highlighted = editing ?: return
        goTo(highlighted)
        render()
    }

    override fun onUnblockClicked() {
        blocked = false
        render()
    }

    override fun onUndoBlockClicked(peer: PeerId) = Unit

    private fun openBlock(name: PeerName, onBlocked: () -> Unit) {
        val dialog = PreviewBlockPeerComponent(name) { output ->
            dialogs.value = ChildSlot()
            if (output == BlockPeerComponent.Output.Blocked) onBlocked()
        }
        dialogs.value = previewSlot(Dialog.Block(dialog))
    }

    override fun onSearchQueryChanged(query: String) {
        if (searchQuery == null) return
        searchQuery = query
        searchCurrent = searchMatches(query).lastOrNull()
        searchCurrent?.let(::goTo)
        render()
    }

    override fun onSearchOlderClicked() = stepSearch(-1)

    override fun onSearchNewerClicked() = stepSearch(+1)

    override fun onSearchClosed() {
        searchQuery = null
        searchCurrent = null
        render()
    }

    private fun stepSearch(step: Int) {
        val matches = searchMatches(searchQuery ?: return)
        val index = matches.indexOf(searchCurrent)
        if (index < 0) return
        searchCurrent = matches.getOrNull(index + step) ?: return
        goTo(searchCurrent)
        render()
    }

    /** Text messages that hold [query], oldest first. */
    private fun searchMatches(query: String): List<MessageKey> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return entries.mapNotNull { entry ->
            val message = entry as? PreviewEntry.Message ?: return@mapNotNull null
            val text = (message.body as? Body.Text)?.text ?: return@mapNotNull null
            message.key.takeIf { text.contains(needle, ignoreCase = true) }
        }
    }

    override fun onSelectionCancelled() {
        selection = emptySet()
        render()
    }

    override fun onSelectionActionClicked(action: SelectionAction) {
        val keys = entries.filterIsInstance<PreviewEntry.Message>().map { it.key }.filter { it in selection }
        when (action) {
            SelectionAction.Copy -> {
                onSelectionCancelled()
                noticeEvents.tryEmit(Notice.Copied)
            }
            SelectionAction.Edit -> keys.singleOrNull()?.let(::edit)
            SelectionAction.Forward -> openForward(keys, photo = false)
            SelectionAction.Delete -> openDelete(keys)
        }
    }

    private fun onMessageMenuOutput(key: MessageKey, output: MessageMenuComponent.Output) {
        closeMenu()
        when (output) {
            MessageMenuComponent.Output.Dismissed -> Unit
            is MessageMenuComponent.Output.ReactionToggled -> toggleReaction(key, output.reaction.emoji)
            MessageMenuComponent.Output.MoreReactions -> openEmojiPicker(key, query = "")
            is MessageMenuComponent.Output.ActionClicked -> when (output.action) {
                MessageMenuComponent.MessageAction.SendAgain -> onSendAgainClicked(key)
                MessageMenuComponent.MessageAction.Reply -> onMessageSwiped(key)
                MessageMenuComponent.MessageAction.Share, MessageMenuComponent.MessageAction.Save -> Unit
                MessageMenuComponent.MessageAction.Copy -> noticeEvents.tryEmit(Notice.Copied)
                MessageMenuComponent.MessageAction.SelectText -> (messageOf(key)?.body as? Body.Text)?.let {
                    sheets.value = previewSlot(Sheet.SelectText(PreviewSelectTextComponent(it.text, ::closeSheet)))
                }
                MessageMenuComponent.MessageAction.Forward ->
                    openForward(listOf(key), photo = messageOf(key)?.body !is Body.Text)
                MessageMenuComponent.MessageAction.Edit -> edit(key)
                MessageMenuComponent.MessageAction.Info -> openInfo(key)
                MessageMenuComponent.MessageAction.Delete -> openDelete(listOf(key))
                MessageMenuComponent.MessageAction.Select -> toggleSelection(key)
                MessageMenuComponent.MessageAction.Block -> messageOf(key)?.author?.let { author ->
                    openBlock(author.name) { noticeEvents.tryEmit(Notice.Blocked(author.id, author.name)) }
                }
            }
        }
    }

    private fun onChatMenuOutput(output: ChatMenuComponent.Output) {
        closeMenu()
        if (output !is ChatMenuComponent.Output.ItemClicked) return
        when (output.item) {
            ChatMenuComponent.ChatMenuItem.ViewProfile -> onOutput(Output.OpenProfile(CHAT))
            ChatMenuComponent.ChatMenuItem.Search -> {
                selection = emptySet()
                if (searchQuery == null) searchQuery = ""
            }
            ChatMenuComponent.ChatMenuItem.Mute -> muted = true
            ChatMenuComponent.ChatMenuItem.Unmute -> muted = false
            ChatMenuComponent.ChatMenuItem.ClearHistory -> {
                entries = emptyList()
                selection = emptySet()
                reply = null
            }
            ChatMenuComponent.ChatMenuItem.Block -> openBlock(current.value.peer.name) {
                blocked = true
                render()
            }
            ChatMenuComponent.ChatMenuItem.Unblock -> blocked = false
        }
        render()
    }

    private fun openInfo(key: MessageKey) {
        val message = messageOf(key) ?: return
        val info = if (key == MessageKey("2")) {
            PreviewMessageInfoComponent.SAMPLE
        } else {
            val at = Moment(DayLabel.Today, message.time)
            val steps = when (message.status) {
                MessageStatus.Sent -> listOf(MessageInfoComponent.StepKind.Sent)
                MessageStatus.Delivered -> listOf(MessageInfoComponent.StepKind.Sent, MessageInfoComponent.StepKind.Delivered)
                MessageStatus.Read -> MessageInfoComponent.StepKind.entries
                else -> emptyList()
            }
            MessageInfoComponent.Model(
                body = message.body,
                mine = message.mine,
                status = message.status,
                at = at,
                steps = steps.map { MessageInfoComponent.Step(it, at) },
                transport = transport,
                path = when (reach) {
                    Reach.Nearby -> MessageInfoComponent.Path.Direct
                    is Reach.ViaHops -> MessageInfoComponent.Path.ViaHops(reach.hops)
                    is Reach.OutOfRange -> null
                },
            )
        }
        sheets.value = previewSlot(Sheet.Info(PreviewMessageInfoComponent(info, onDismissedCallback = ::closeSheet)))
    }

    private fun openEmojiPicker(key: MessageKey, query: String) {
        val message = messageOf(key) ?: return
        val picker = PreviewEmojiPickerComponent(
            query = query,
            mine = message.mineRx.toSet(),
            onOutput = { output ->
                closeSheet()
                if (output is EmojiPickerComponent.Output.Toggled) toggleReaction(key, output.emoji)
            },
        )
        sheets.value = previewSlot(Sheet.EmojiPicker(picker))
    }

    private fun openAttach(mode: PreviewAttachComponent.Mode) {
        if (blocked) return
        val attach = PreviewAttachComponent(mode) { output ->
            closeSheet()
            if (output is AttachComponent.Output.Sent) {
                val album = PreviewEntry.Message(
                    key = MessageKey("p${nextKey++}"),
                    mine = true,
                    body = photos("p$nextKey", output.count),
                    time = nextTime(),
                    status = MessageStatus.Sending,
                )
                entries = entries + album
                render()
            }
        }
        sheets.value = previewSlot(Sheet.Attach(attach))
    }

    private fun openForward(keys: List<MessageKey>, photo: Boolean) {
        if (keys.isEmpty()) return
        val forward = PreviewForwardComponent(photo = photo) { output ->
            closeSheet()
            if (output is ForwardComponent.Output.Sent) onSelectionCancelled()
        }
        sheets.value = previewSlot(Sheet.Forward(forward))
    }

    private fun openDelete(keys: List<MessageKey>) {
        if (keys.isEmpty()) return
        val dialog = PreviewDeleteMessagesComponent(count = keys.size, peer = SAM) { output ->
            dialogs.value = ChildSlot()
            if (output is DeleteMessagesComponent.Output.Deleted) {
                entries = entries.filterNot { it is PreviewEntry.Message && it.key in keys }
                selection = emptySet()
                if (keys.any { it == reply }) reply = null
                render()
            }
        }
        dialogs.value = previewSlot(Dialog.DeleteMessages(dialog))
    }

    private fun openRecorder(phase: VoiceRecorderComponent.Phase) {
        val component = PreviewVoiceRecorderComponent(phase) { output ->
            recorder.value = ChildSlot()
            if (output is VoiceRecorderComponent.Output.Sent) {
                val sent = PreviewEntry.Message(
                    key = MessageKey("p${nextKey++}"),
                    mine = true,
                    body = Body.Voice(output.duration, output.levels.takeLast(40), played = true, position = null, progress = null),
                    time = nextTime(),
                    status = if (reach is Reach.OutOfRange) MessageStatus.Queued else MessageStatus.Sending,
                )
                entries = entries + sent
                render()
            }
        }
        recorder.value = previewSlot(component)
    }

    private fun closeMenu() {
        menus.value = ChildSlot()
    }

    private fun closeSheet() {
        sheets.value = ChildSlot()
    }

    private fun toggleSelection(key: MessageKey) {
        if (messageOf(key) == null) return
        selection = if (key in selection) selection - key else selection + key
        render()
    }

    private fun toggleReaction(key: MessageKey, emoji: String) {
        val mine = messageOf(key)?.mineRx ?: return
        if (emoji !in mine && mine.size >= MessageReactions.MAX_PER_PERSON) {
            noticeEvents.tryEmit(Notice.ReactionLimit(MessageReactions.MAX_PER_PERSON))
            return
        }
        updateMessage(key) { message ->
            if (emoji in message.mineRx) {
                message.copy(mineRx = message.mineRx - emoji, pendingRx = message.pendingRx - emoji)
            } else {
                message.copy(
                    mineRx = message.mineRx + emoji,
                    pendingRx = if (reach is Reach.OutOfRange) message.pendingRx + emoji else message.pendingRx,
                )
            }
        }
    }

    private fun updateMessage(key: MessageKey, change: (PreviewEntry.Message) -> PreviewEntry.Message) {
        entries = entries.map { if (it is PreviewEntry.Message && it.key == key) change(it) else it }
        render()
    }

    private fun messageOf(key: MessageKey): PreviewEntry.Message? =
        entries.firstOrNull { it is PreviewEntry.Message && it.key == key } as? PreviewEntry.Message

    private fun nextTime(): String = "14:${(minute++).coerceAtMost(59)}"

    private fun render() {
        current.value = modelOf()
    }

    private fun modelOf(): Model {
        val messages = entries.filterIsInstance<PreviewEntry.Message>()
        val selected = messages.filter { it.key in selection }
        return Model(
            kind = kind,
            peer = Peer(name = SAM, initial = "S", colorIndex = 5, verified = true, favorite = true, muted = muted, avatar = SAM_AVATAR),
            reach = reach,
            transport = transport,
            noPeers = noPeers,
            inArea = inArea,
            greeting = Greeting.takeIf { can.hasGreeting && entries.isEmpty() && !blocked },
            hasMenu = can.hasMenu,
            canSelect = can.canSelect,
            canReply = !blocked && can.canReply,
            canReact = !blocked && can.canReact,
            items = itemsOf(messages),
            place = place,
            composer = Composer(
                text = text,
                canSend = !blocked && MessageText.normalize(text, can.maxTextBytes) != null,
                counter = counterOf(text, can.maxTextBytes),
                reply = reply.takeIf { editing == null }?.let { key -> messages.firstOrNull { it.key == key }?.toQuote() },
                toOutbox = editing == null && can.hasDeliveryInfo && reach is Reach.OutOfRange,
                canAttach = editing == null && can.canAttach,
                voice = if (kind == ChatKind.Live || editing != null) Voice.None else voice,
                blocked = blocked,
                nobodyNear = inArea == 0,
                editing = editing?.let { key -> ChatComponent.Editing(key, messageOf(key)?.body ?: Body.Text("")) },
            ),
            selection = if (selected.isEmpty()) {
                null
            } else {
                Selection(
                    count = selected.size,
                    actions = SelectionAction.entries.filter { it != SelectionAction.Edit || can.canEdit && selected.singleOrNull()?.mine == true },
                    copyText = selected.mapNotNull { (it.body as? Body.Text)?.text }.joinToString("\n"),
                )
            },
            search = searchQuery?.let { query ->
                val matches = searchMatches(query)
                val index = matches.indexOf(searchCurrent)
                ChatComponent.Search(
                    query = query,
                    count = matches.size,
                    position = if (index < 0) 0 else matches.size - index,
                    canGoOlder = index > 0,
                    canGoNewer = index >= 0 && index < matches.lastIndex,
                )
            },
        )
    }

    private fun itemsOf(messages: List<PreviewEntry.Message>): List<Item> {
        if (entries.isEmpty()) return emptyList()
        val items = ArrayList<Item>(entries.size + 2)
        firstLineOf(kind)?.let { items += it }
        items += Item.Day(DayLabel.Today)
        for (entry in entries) {
            items += when (entry) {
                is PreviewEntry.Line -> entry.item
                is PreviewEntry.Message -> Item.Message(
                    key = entry.key,
                    mine = entry.mine,
                    body = entry.body,
                    time = entry.time,
                    status = entry.status,
                    note = entry.note,
                    quote = entry.quote?.let { key ->
                        messages.firstOrNull { it.key == key }?.toQuote()
                    },
                    reactions = reactionsOf(entry.peerRx, entry.mineRx, entry.pendingRx),
                    selected = entry.key in selection,
                    highlighted = entry.key == highlighted || entry.key == searchCurrent,
                    highlight = if (entry.key == highlighted || entry.key == searchCurrent) moves else 0,
                    sendAgain = entry.sendAgain,
                    canReply = entry.note != Note.NotSent,
                    forwardedFrom = entry.forwardedFrom,
                    author = entry.author,
                    edited = entry.edited,
                )
            }
        }
        return joinRuns(items)
    }
}

private val CHAT = ChatId(1)
private val SAM = PeerName(nickname = "Sam K.", code = "7C41")

/** "Battery at 40%. I stay near the tent.": the message the design's menus and sheets open on. */
private val BATTERY = MessageKey("3")

/** A message or a line of the Preview list, with what the Preview can change on it. */
private sealed interface PreviewEntry {
    class Line(val item: Item) : PreviewEntry

    data class Message(
        val key: MessageKey,
        val mine: Boolean,
        val body: Body,
        val time: String,
        val status: MessageStatus? = null,
        val note: Note? = null,
        val quote: MessageKey? = null,
        val peerRx: List<String> = emptyList(),
        val mineRx: List<String> = emptyList(),
        val pendingRx: Set<String> = emptySet(),
        val sendAgain: Boolean = false,
        val forwardedFrom: String? = null,
        val author: Author? = null,
        val edited: Boolean = false,
    ) : PreviewEntry {
        fun toQuote() = Quote(key, mine && forwardedFrom == null, body, forwardedFrom, author?.name, avatar = author?.avatar)
    }
}

private fun text(key: String, mine: Boolean, text: String, time: String, status: MessageStatus? = null) =
    PreviewEntry.Message(MessageKey(key), mine, Body.Text(text), time, status)

private fun notSent() =
    text("n1", mine = true, "Is anyone at the gate?", "14:41").copy(note = Note.NotSent, sendAgain = true)

private fun kindOf(state: PreviewChatComponent.State): ChatKind = when (state) {
    PreviewChatComponent.State.Saved, PreviewChatComponent.State.SavedEmpty -> ChatKind.Saved
    PreviewChatComponent.State.Live,
    PreviewChatComponent.State.LiveEmpty,
    PreviewChatComponent.State.LiveNames,
    PreviewChatComponent.State.LiveNotSent,
    PreviewChatComponent.State.LiveLeft,
    -> ChatKind.Live
    else -> ChatKind.Private(SAM.code)
}

private fun inAreaOf(state: PreviewChatComponent.State): Int? = when {
    kindOf(state) != ChatKind.Live -> null
    state == PreviewChatComponent.State.LiveLeft -> 0
    else -> 12
}

private fun author(id: Long, nickname: String?, avatar: Avatar, verified: Boolean = false): Author {
    val peer = PeerId(id)
    val name = PeerName(nickname, peer.code)
    return Author(peer, name, name.initial, avatar, verified)
}

private val SAM_AVATAR = Avatar.Emoji(index = 5, color = 13)

private val ALEX = author(0x371C_0000_0000_0001, "Alex", Avatar.Shape(index = 12, color = 11))
private val OTHER_ALEX = author(0x50E0_0000_0000_0002, "Alex", Avatar.Emoji(index = 27, color = 1))
private val NINO = author(0x62A4_0000_0000_0003, "Nino", Avatar.Letter(color = 18), verified = true)
private val NAMELESS = author(0x19D3_0000_0000_0004, null, Avatar.Shape(index = 42, color = 5))
private val LONG_NAME = author(0x2B8D_0000_0000_0005, "Mariam Beridze from the north side", Avatar.Emoji(index = 22, color = 15))
private val RIGHT_TO_LEFT = author(0x48F1_0000_0000_0006, "\u05E0\u05D5\u05E2\u05D4", Avatar.Letter(color = 12))

private fun liveNames(): List<PreviewEntry> = listOf(
    text("l1", mine = false, "Who has a map of the north side?", "14:10").copy(author = LONG_NAME),
    text("l2", mine = false, "Paper is fine", "14:10").copy(author = LONG_NAME),
    text("l3", mine = false, "I have one", "14:11").copy(author = RIGHT_TO_LEFT, quote = MessageKey("l1")),
    text("l4", mine = false, "Me too", "14:12").copy(author = NAMELESS, quote = MessageKey("l3")),
)

private fun live(): List<PreviewEntry> = listOf(
    text("l1", mine = false, "Does anyone have a power bank?", "14:10").copy(author = ALEX),
    text("l2", mine = false, "Mine is at 5%", "14:10").copy(author = ALEX),
    text("l3", mine = false, "Yes, at tent 4", "14:11").copy(author = NINO, quote = MessageKey("l1")),
    PreviewEntry.Line(Item.System("l4", SystemEvent.JoinedArea, null, OTHER_ALEX.name)),
    text("l5", mine = false, "Is the water point open?", "14:12").copy(author = OTHER_ALEX),
    text("l6", mine = false, "Until 20:00", "14:13").copy(author = NAMELESS),
    text("l7", mine = true, "Thanks, I am on my way", "14:14"),
)

private fun line(id: String, event: SystemEvent, time: String?) = PreviewEntry.Line(Item.System(id, event, time))

/** The design's `base`: 1 in, 2 out (read), 3 in. */
private fun base(): List<PreviewEntry.Message> = listOf(
    text("1", mine = false, "Are you still at the camp?", "14:02"),
    text("2", mine = true, "Yes, at the east side near the water point", "14:03", MessageStatus.Read)
        .copy(note = Note.Read("14:04")),
    text("3", mine = false, "Battery at 40%. I stay near the tent.", "14:05"),
)

/** The design's `more`: a file and two texts going out. */
private fun more(): List<PreviewEntry.Message> = listOf(
    PreviewEntry.Message(
        key = MessageKey("4"),
        mine = true,
        body = Body.File("trail-map.pdf", bytes = 840_000, photo = false, transport = Transport.FastTransfer, transfer = null),
        time = "14:06",
        status = MessageStatus.Delivered,
    ),
    text("5", mine = true, "Good. Meet at the north gate at 18:00", "14:07", MessageStatus.Sent),
    text("6", mine = true, "Bring the power bank", "14:08", MessageStatus.Sending),
)

private fun quoteReply() =
    text("7", mine = true, "I bring the power bank", "14:09", MessageStatus.Sent).copy(quote = BATTERY)

/** Shapes and blurred pictures of photos that are not here; the UI shows them as covered or arriving ones. */
private val SAMPLES = listOf(
    Photo(MessageKey(""), 1280, 960, "LEHV6nWB2yk8pyo0adR*.7kCMdnj"),
    Photo(MessageKey(""), 960, 1280, "LGF5]+Yk^6#M@-5c,1J5@[or[Q6."),
    Photo(MessageKey(""), 1280, 720, "L6PZfSi_.AyE_3t7t7R**0o#DgR4"),
    Photo(MessageKey(""), 1000, 1000, "LKO2:N%2Tw=w]~RBVZRi};RPxuwH"),
)

private fun photos(key: String, count: Int, caption: String = "", covered: Boolean = false, arrivals: List<Arrival?> = emptyList()): Body.Photos =
    Body.Photos(
        photos = List(count) { SAMPLES[it % SAMPLES.size].copy(key = MessageKey("$key-$it"), arrival = arrivals.getOrNull(it)) },
        caption = caption,
        covered = covered,
    )

private fun album(key: String, mine: Boolean, count: Int, time: String, status: MessageStatus?, caption: String = "") =
    PreviewEntry.Message(key = MessageKey(key), mine = mine, body = photos(key, count, caption), time = time, status = status)

private fun file(state: FileState, mine: Boolean, askAgain: Boolean = false): PreviewEntry.Message {
    val key = MessageKey("file-$state-$askAgain")
    val file = MessageFile("trail-map.pdf", size = 840_000, state, bytesHere = 320_000, canAskAgain = askAgain)
    val message = ChatMessage(key, text = if (state == FileState.Complete) "Water points are marked" else "", mine, status = null, at = Instant.fromEpochMilliseconds(0), file = file)
    val status = if (!mine) null else if (state == FileState.Complete) MessageStatus.Read else MessageStatus.Delivered
    return PreviewEntry.Message(key, mine, fileBody(message, file, blocked = false), time = "14:10", status = status)
}

private fun photoFile(note: Note?, transfer: Transfer?) = PreviewEntry.Message(
    key = MessageKey("img"),
    mine = false,
    body = Body.File("IMG_2041.jpg", bytes = 18_000_000, photo = true, transport = Transport.FastTransfer, transfer = transfer),
    time = "14:10",
    note = note,
)

private fun entriesOf(state: PreviewChatComponent.State): List<PreviewEntry> {
    val base = base()
    val more = more()
    return when (state) {
        PreviewChatComponent.State.Normal,
        PreviewChatComponent.State.Search,
        PreviewChatComponent.State.Typing,
        PreviewChatComponent.State.TypingLong,
        PreviewChatComponent.State.Replying,
        PreviewChatComponent.State.Editing,
        PreviewChatComponent.State.Muted,
        -> base + more
        PreviewChatComponent.State.Edited -> base + more.dropLast(1) + text("6", mine = true, "OK", "14:08", MessageStatus.Read).copy(edited = true)
        PreviewChatComponent.State.Empty -> emptyList()
        PreviewChatComponent.State.NoPeers -> base +
            text("8", mine = true, "Meet at the north gate at 18:00", "14:07", MessageStatus.Queued)
                .copy(note = Note.Queued(failsInHours = null))
        PreviewChatComponent.State.OutOfRange -> base + listOf(
            line("out", SystemEvent.WentOutOfRange, "14:20"),
            text("8", mine = true, "Did you get the map photo?", "14:24", MessageStatus.Queued),
            text("9", mine = true, "Reply when you are back in range", "14:25", MessageStatus.Queued)
                .copy(note = Note.Queued(failsInHours = 47)),
        )
        PreviewChatComponent.State.Error -> base +
            text("8", mine = true, "Meet at the north gate at 18:00", "13:58", MessageStatus.Failed)
                .copy(note = Note.Failed, sendAgain = true)
        PreviewChatComponent.State.LimitNear, PreviewChatComponent.State.LimitOver -> base + more.take(2)
        PreviewChatComponent.State.ReplySent -> base + more + quoteReply()
        PreviewChatComponent.State.QuoteJump -> base + quoteReply()
        PreviewChatComponent.State.Reactions -> listOf(
            base[0],
            base[1].copy(peerRx = listOf(QuickReaction.ThumbsUp.emoji)),
            base[2].copy(mineRx = listOf(QuickReaction.FoldedHands.emoji)),
        ) + more
        PreviewChatComponent.State.ReactionPending -> listOf(
            base[0],
            base[1],
            base[2].copy(mineRx = listOf("🙏"), pendingRx = setOf("🙏")),
            line("out", SystemEvent.WentOutOfRange, "14:20"),
            text("9", mine = true, "Reply when you are back in range", "14:25", MessageStatus.Queued)
                .copy(note = Note.Queued(failsInHours = 47)),
        )
        PreviewChatComponent.State.ReactionsMany -> listOf(
            base[0],
            base[1].copy(peerRx = listOf("👍", "🔥"), mineRx = listOf("👍")),
            base[2].copy(peerRx = listOf("🙏"), mineRx = listOf("🙏", "🔥", "😂", "❤️", "🎉", "👀")),
        ) + more
        PreviewChatComponent.State.Unread -> base.drop(1) + more + listOf(
            PreviewEntry.Line(Item.NewMessages(2)),
            text("10", mine = false, "I see your torch from here", "14:12"),
            text("11", mine = false, "Coming to the gate now", "14:13"),
        )
        PreviewChatComponent.State.Select -> base + more
        PreviewChatComponent.State.Blocked -> base + line("block", SystemEvent.Blocked, "14:30")
        PreviewChatComponent.State.Voice -> base + listOf(
            PreviewEntry.Message(
                key = MessageKey("v1"),
                mine = false,
                body = Body.Voice("0:21", VOICE_LEVELS, played = false, position = null, progress = null),
                time = "14:31",
            ),
            PreviewEntry.Message(
                key = MessageKey("v2"),
                mine = true,
                body = Body.Voice("0:12", VOICE_LEVELS, played = true, position = "0:05", progress = 0.4f),
                time = "14:32",
                status = MessageStatus.Delivered,
            ),
        )
        PreviewChatComponent.State.Albums -> listOf(
            album("a1", mine = true, 1, "14:10", MessageStatus.Delivered),
            album("a2", mine = false, 2, "14:12", null, caption = "The water point is behind the red tent"),
            album("a3", mine = true, 3, "14:14", MessageStatus.Sent),
            album("a4", mine = false, 4, "14:16", null),
            album("a6", mine = true, 6, "14:18", MessageStatus.Delivered, caption = "From the trail"),
        )
        PreviewChatComponent.State.AlbumTiles -> listOf(
            text("t1", mine = false, "Photos from the trail", "14:20"),
            PreviewEntry.Message(
                key = MessageKey("t2"),
                mine = false,
                body = photos("t2", 4, arrivals = listOf(Arrival.Partly(0, 34), Arrival.Partly(12, 34), Arrival.NotReceived, null)),
                time = "14:20",
            ),
            PreviewEntry.Message(key = MessageKey("t3"), mine = false, body = photos("t3", 1, covered = true), time = "14:21"),
        )
        PreviewChatComponent.State.AlbumQueued -> base.take(2) + listOf(
            line("out", SystemEvent.WentOutOfRange, "14:20"),
            album("q1", mine = true, 2, "14:24", MessageStatus.Queued).copy(note = Note.Queued(failsInHours = 47)),
        )
        PreviewChatComponent.State.QueuedMedia -> base.take(2) + listOf(
            album("q1", mine = true, 1, "14:24", MessageStatus.Queued),
            PreviewEntry.Message(
                key = MessageKey("q2"),
                mine = true,
                body = Body.File("water-points.pdf", bytes = 2_400_000, photo = false, transport = null, transfer = null),
                time = "14:25",
                status = MessageStatus.Queued,
                note = Note.WaitsForNearby,
            ),
        )
        PreviewChatComponent.State.MediaTransfer -> base.take(2) + photoFile(
            note = null,
            transfer = Transfer(
                progress = 0.42f,
                doneBytes = 7_600_000,
                totalBytes = 18_000_000,
                transport = Transport.FastTransfer,
                waiting = false,
                cancellable = true,
            ),
        )
        PreviewChatComponent.State.FilesOfPeer -> FileState.entries.map { file(it, mine = false) } +
            file(FileState.Cancelled, mine = false, askAgain = true) + file(FileState.Broken, mine = false, askAgain = true)
        PreviewChatComponent.State.FilesOfYours ->
            (FileState.entries - setOf(FileState.NoSpace, FileState.Broken)).map { file(it, mine = true) }
        PreviewChatComponent.State.Saved -> listOf(
            text("s1", mine = true, "Meet at the north gate at 18:00", "14:02").copy(forwardedFrom = "3F2A"),
            text("s2", mine = true, "Bring the map", "14:05").copy(quote = MessageKey("s1")),
        )
        PreviewChatComponent.State.SavedEmpty, PreviewChatComponent.State.LiveEmpty -> emptyList()
        PreviewChatComponent.State.Live -> live()
        PreviewChatComponent.State.LiveNames -> liveNames()
        PreviewChatComponent.State.LiveNotSent -> live() + notSent()
        PreviewChatComponent.State.LiveLeft -> live() + line("left", SystemEvent.LeftArea, "14:40") + notSent()
        PreviewChatComponent.State.MediaPaused -> base.take(2) + listOf(
            line("out", SystemEvent.WentOutOfRange, "14:12"),
            photoFile(note = Note.Paused, transfer = null),
        )
    }
}

private fun reachOf(state: PreviewChatComponent.State): Reach =
    when (state) {
        PreviewChatComponent.State.NoPeers -> Reach.OutOfRange(lastSeen = null)
        PreviewChatComponent.State.OutOfRange,
        PreviewChatComponent.State.ReactionPending,
        PreviewChatComponent.State.AlbumQueued,
        -> Reach.OutOfRange(lastSeen = "14:20")
        PreviewChatComponent.State.MediaPaused -> Reach.OutOfRange(lastSeen = "14:12")
        PreviewChatComponent.State.Error, PreviewChatComponent.State.QueuedMedia -> Reach.ViaHops(2)
        else -> Reach.Nearby
    }

private fun transportOf(state: PreviewChatComponent.State): Transport? =
    when (reachOf(state)) {
        is Reach.OutOfRange -> null
        is Reach.ViaHops -> Transport.Bluetooth
        Reach.Nearby -> if (state == PreviewChatComponent.State.Empty) Transport.Bluetooth else Transport.FastTransfer
    }

private fun textOf(state: PreviewChatComponent.State): String =
    when (state) {
        PreviewChatComponent.State.Typing, PreviewChatComponent.State.Replying -> "On my way, 5 minutes"
        PreviewChatComponent.State.TypingLong ->
            "On my way. I take the path along the river, then past the water point and the first aid tent. " +
                "If the bridge is closed I go round by the north gate. Wait for me at the tent."
        PreviewChatComponent.State.LiveLeft -> "I wait until 15:00"
        PreviewChatComponent.State.LimitNear -> longText(3_784)
        PreviewChatComponent.State.LimitOver -> longText(4_120)
        else -> ""
    }

/** ASCII text of exactly [bytes] bytes that does not end in a space (the counter counts trimmed text). */
private fun longText(bytes: Int): String {
    val words = "Water points: east side, north gate, tent 7. "
    val raw = words.repeat(bytes / words.length + 1).take(bytes)
    return if (raw.last() == ' ') raw.dropLast(1) + "." else raw
}

private val VOICE_LEVELS: List<Float> = List(40) { i ->
    listOf(0.25f, 0.6f, 0.9f, 0.5f, 0.35f, 0.8f, 1f, 0.45f)[i % 8] * if (i % 13 < 2) 0.4f else 1f
}
