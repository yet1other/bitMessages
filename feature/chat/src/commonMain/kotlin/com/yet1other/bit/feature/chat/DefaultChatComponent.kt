package com.yet1other.bit.feature.chat

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.operator.map
import com.arkivanov.essenty.backhandler.BackCallback
import com.arkivanov.essenty.lifecycle.doOnDestroy
import com.arkivanov.essenty.lifecycle.subscribe
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.arkivanov.mvikotlin.extensions.coroutines.labels
import com.yet1other.bit.common.decompose.asValue
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.domain.chat.ChatCapabilities
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatKind
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatPlace
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.chat.FileState
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.PhotoState
import com.yet1other.bit.domain.outbox.canSendAgain
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.domain.storage.storing
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.chat.ChatComponent.Dialog
import com.yet1other.bit.feature.chat.ChatComponent.FileRequest
import com.yet1other.bit.feature.chat.ChatComponent.FileTap
import com.yet1other.bit.feature.chat.ChatComponent.Menu
import com.yet1other.bit.feature.chat.ChatComponent.Notice
import com.yet1other.bit.feature.chat.ChatComponent.Output
import com.yet1other.bit.feature.chat.ChatComponent.Page
import com.yet1other.bit.feature.chat.ChatComponent.Panel
import com.yet1other.bit.feature.chat.ChatComponent.SelectionAction
import com.yet1other.bit.feature.chat.ChatComponent.Sheet
import com.yet1other.bit.feature.chat.dialog.clear.ClearHistoryComponent
import com.yet1other.bit.feature.chat.dialog.delete.DeleteMessagesComponent
import com.yet1other.bit.feature.chat.emoji.EmojiText
import com.yet1other.bit.feature.chat.files.ChatFiles
import com.yet1other.bit.feature.chat.files.FilePlace
import com.yet1other.bit.feature.chat.mapper.captions
import com.yet1other.bit.feature.chat.mapper.clockOf
import com.yet1other.bit.feature.chat.mapper.fileBody
import com.yet1other.bit.feature.chat.mapper.hasMenu
import com.yet1other.bit.feature.chat.mapper.toModel
import com.yet1other.bit.feature.chat.mapper.voiceClock
import com.yet1other.bit.feature.chat.menu.author.AuthorMenuComponent
import com.yet1other.bit.feature.chat.menu.chat.ChatMenuComponent
import com.yet1other.bit.feature.chat.menu.link.LinkMenuComponent
import com.yet1other.bit.feature.chat.menu.message.MessageMenuComponent
import com.yet1other.bit.feature.chat.panel.attach.AttachPanelComponent
import com.yet1other.bit.feature.chat.panel.emoji.EmojiPanelComponent
import com.yet1other.bit.feature.chat.photos.PhotosComponent
import com.yet1other.bit.feature.chat.photos.PickedPhoto
import com.yet1other.bit.feature.chat.sendfile.PickedFile
import com.yet1other.bit.feature.chat.sendfile.SendFileComponent
import com.yet1other.bit.feature.chat.sheet.emoji.EmojiPickerComponent
import com.yet1other.bit.feature.chat.sheet.forward.ForwardComponent
import com.yet1other.bit.feature.chat.sheet.forward.ForwardResult
import com.yet1other.bit.feature.chat.sheet.info.MessageInfoComponent
import com.yet1other.bit.feature.chat.sheet.reactions.ReactionsComponent
import com.yet1other.bit.feature.chat.sheet.text.SelectTextComponent
import com.yet1other.bit.feature.chat.store.ChatStore
import com.yet1other.bit.feature.chat.store.ChatStoreFactory
import com.yet1other.bit.feature.chat.store.album
import com.yet1other.bit.feature.chat.store.albumKeys
import com.yet1other.bit.feature.chat.store.canGoAgain
import com.yet1other.bit.feature.chat.store.captioned
import com.yet1other.bit.feature.chat.store.covered
import com.yet1other.bit.feature.chat.store.editable
import com.yet1other.bit.feature.chat.store.forwardable
import com.yet1other.bit.feature.chat.store.leastFar
import com.yet1other.bit.feature.chat.store.reacted
import com.yet1other.bit.feature.chat.store.withoutPeer
import com.yet1other.bit.feature.chat.viewer.PhotoViewerComponent
import com.yet1other.bit.feature.chat.voice.VoiceRecorderComponent
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * The chat as M2 can do it: text, the composer, selection with Copy, Forward and Delete, search in the chat, and the
 * overlays that have a Default (the message menu, the chat menu, message info, the emoji picker, who reacted, the delete
 * and clear history dialogs, Forward), and voice messages where the chat takes them: the
 * recorder in [recorderSlot], sending and playing.
 * Intents for what the Model does not offer do nothing.
 */
internal class DefaultChatComponent(
    componentContext: ComponentContext,
    storeFactory: ChatStoreFactory,
    private val chats: ChatRepository,
    private val wallClock: WallClock,
    private val messageMenu: MessageMenuComponent.Factory,
    private val chatMenu: ChatMenuComponent.Factory,
    private val authorMenu: AuthorMenuComponent.Factory,
    private val linkMenu: LinkMenuComponent.Factory,
    private val messageInfo: MessageInfoComponent.Factory,
    private val selectText: SelectTextComponent.Factory,
    private val emojiPicker: EmojiPickerComponent.Factory,
    private val emojiPanel: EmojiPanelComponent.Factory,
    private val attachPanel: AttachPanelComponent.Factory,
    private val reactions: ReactionsComponent.Factory,
    private val deleteMessages: DeleteMessagesComponent.Factory,
    private val clearHistory: ClearHistoryComponent.Factory,
    private val forward: ForwardComponent.Factory,
    private val recorder: VoiceRecorderComponent.Factory,
    private val photos: PhotosComponent.Factory,
    private val viewer: PhotoViewerComponent.Factory,
    private val sendFile: SendFileComponent.Factory,
    private val files: ChatFiles,
    private val blockPeer: BlockPeerComponent.Factory,
    private val chat: ChatId,
    private val onOutput: (Output) -> Unit,
) : ChatComponent, ComponentContext by componentContext {

    private val store = instanceKeeper.getStore { storeFactory.create(chat) }
    private val zone = TimeZone.currentSystemDefault()
    private val menuNavigation = SlotNavigation<MenuConfig>()
    private val sheetNavigation = SlotNavigation<SheetConfig>()
    private val dialogNavigation = SlotNavigation<DialogConfig>()
    private val panelNavigation = SlotNavigation<PanelConfig>()
    private val recorderNavigation = SlotNavigation<RecorderConfig>()
    private val pageNavigation = SlotNavigation<PageConfig>()

    override val model: Value<ChatComponent.Model> = store.asValue().map { it.toModel(zone, now()) }

    /** Back leaves the edit before the chat, and after everything that opens over it. */
    private val editBack = BackCallback(isEnabled = false) { store.accept(ChatStore.Intent.CancelEdit) }

    init {
        // Registered before the slots and the callbacks below: Back goes to the newest one first.
        backHandler.register(editBack)
    }

    /** Created before the other slots: Back goes to the newest one first, and they all open over the section. */
    override val panelSlot: Value<ChildSlot<*, Panel>> = childSlot(
        source = panelNavigation,
        serializer = PanelConfig.serializer(),
        key = "PanelSlot",
        handleBackButton = true,
        childFactory = ::panel,
    )

    override val menuSlot: Value<ChildSlot<*, Menu>> = childSlot(
        source = menuNavigation,
        serializer = MenuConfig.serializer(),
        key = "MenuSlot",
        handleBackButton = true,
        childFactory = ::menu,
    )

    override val sheetSlot: Value<ChildSlot<*, Sheet>> = childSlot(
        source = sheetNavigation,
        serializer = SheetConfig.serializer(),
        key = "SheetSlot",
        handleBackButton = true,
        childFactory = ::sheet,
    )

    override val dialogSlot: Value<ChildSlot<*, Dialog>> = childSlot(
        source = dialogNavigation,
        serializer = DialogConfig.serializer(),
        key = "DialogSlot",
        handleBackButton = true,
        childFactory = ::dialog,
    )

    private val scope = coroutineScope()

    /** Notices of the component's own: Copy, and how a Forward ended once ForwardSender knows. */
    private val ownNotices = MutableSharedFlow<Notice>(extraBufferCapacity = 1)

    /** The store's refusals, Copy and Forward's result as they happen; nothing is kept for a later collector. */
    override val notices: Flow<Notice> = merge(
        store.labels.mapNotNull { label ->
            when (label) {
                ChatStore.Label.NotSaved -> Notice.NotSaved
                ChatStore.Label.ReactionLimitReached -> Notice.ReactionLimit(store.state.can?.reactionsPerPerson ?: 0)
                ChatStore.Label.ReactionRefused -> Notice.ReactionFailed
                ChatStore.Label.DeleteRefused -> Notice.DeleteFailed
                ChatStore.Label.SendRefused -> Notice.SendFailed
                ChatStore.Label.GreetingRefused -> Notice.GreetingFailed
                ChatStore.Label.StillNobodyNear -> Notice.StillNobodyNear
                ChatStore.Label.NotQueuedAgain -> Notice.SendAgainFailed
                ChatStore.Label.TooOldToSendAgain -> Notice.TooOldToSendAgain
                ChatStore.Label.NoPrivateChat -> Notice.NoPrivateChat
                ChatStore.Label.VoiceSendRefused -> Notice.VoiceSendFailed
                ChatStore.Label.MessageGone -> Notice.MessageGone
                ChatStore.Label.EditRefused -> Notice.TooOldToEdit
                ChatStore.Label.VoiceNotHereYet -> Notice.VoiceNotHereYet
                ChatStore.Label.VoiceNotPlayable -> Notice.VoiceNotPlayable
                is ChatStore.Label.OpenChat -> null
            }
        },
        ownNotices,
    )

    private val _fileRequests = MutableSharedFlow<FileRequest>(extraBufferCapacity = 1)
    override val fileRequests: Flow<FileRequest> = _fileRequests

    /** One system screen at a time; it goes on for a moment, until that screen is up. */
    private var requesting: Job? = null

    /**
     * The recorder replaces the composer row. Back deletes the note and keeps the chat open. Not saved: a recorder made
     * again would start recording by itself, so after a restore the composer comes back and the draft goes with the
     * drafts cleaned at the next start.
     */
    override val recorderSlot: Value<ChildSlot<*, VoiceRecorderComponent>> = childSlot(
        source = recorderNavigation,
        serializer = null,
        key = "RecorderSlot",
        handleBackButton = true,
        childFactory = { config, context -> recorder(context, chat, config.handsFree, ::onRecorderOutput) },
    )

    /** The field's cursor or selection, as the UI last told it; null is the end of the text (a restored draft). */
    private var cursor: IntRange? = null

    /** The message whose text the field has; null for the draft. */
    private var edited: MessageKey? = null

    /** Runs for [SEND_PAUSE_MS] after an edit ends, and Send does nothing meanwhile. */
    private var sendPause: Job? = null

    /** Back closes the search before it leaves the chat. */
    private val searchBack = BackCallback(isEnabled = false) { store.accept(ChatStore.Intent.CloseSearch) }

    /** Back ends selection mode first (selection can start while searching). */
    private val selectionBack = BackCallback(isEnabled = false) { store.accept(ChatStore.Intent.ClearSelection) }

    init {
        // Registered after searchBack, so selection mode takes back first.
        backHandler.register(searchBack)
        backHandler.register(selectionBack)
        val watch = store.asValue().subscribe {
            editBack.isEnabled = it.editing != null
            searchBack.isEnabled = it.search != null
            selectionBack.isEnabled = it.selection.isNotEmpty()
            closeWithoutMessage(it)
            // The header of a restored chat comes later.
            if (it.header != null && !it.attaches() && panelSlot.value.child?.instance is Panel.Attach) panelNavigation.dismiss()
            if (it.editing?.key != edited) {
                // Another text is in the field now, and the cursor was in the one before.
                val ended = it.editing == null
                edited = it.editing?.key
                cursor = null
                sendPause?.cancel()
                sendPause = if (ended) scope.launch { delay(SEND_PAUSE_MS) } else null
            }
        }
        lifecycle.doOnDestroy(watch::cancel)
        scope.launch { store.labels.collect { if (it is ChatStore.Label.OpenChat) onOutput(Output.OpenChat(it.chat)) } }
        // Read receipts only while the chat is in front; typing stops when it leaves.
        lifecycle.subscribe(
            onResume = { store.accept(ChatStore.Intent.Visible(true)) },
            onPause = { store.accept(ChatStore.Intent.Visible(false)) },
        )
    }

    /**
     * Created last: Back goes to the newest one first, and a page covers everything. Never saved: the system gives what was picked
     * for this run of the app only, and no picture goes to saved state.
     */
    override val pageSlot: Value<ChildSlot<*, Page>> = childSlot(
        source = pageNavigation,
        serializer = null,
        key = "PageSlot",
        handleBackButton = true,
        childFactory = ::page,
    )

    /** Came before the header, so before it is known what this chat takes: the app may have been ended while the camera was open. */
    private var early = emptyList<PickedPhoto>()
    private var earlyFile: PickedFile? = null

    /** As the overlays that are open know it. */
    private var blocked = false

    init {
        // After the page's slot, which it opens.
        val watch = store.asValue().subscribe { state ->
            if (state.header == null) return@subscribe
            if (state.blocked != blocked) {
                blocked = state.blocked
                onBlockedChanged()
            }
            val photos = early
            early = emptyList()
            onPhotosPicked(photos)
            val file = earlyFile
            earlyFile = null
            file?.let(::onFilePicked)
        }
        lifecycle.doOnDestroy {
            watch.cancel()
            early.forEach(PickedPhoto::discard)
        }
    }

    /** What is open and goes to the peer closes with a block, and nothing of it is sent. What stays on this phone stays open. */
    private fun onBlockedChanged() {
        // They offer what the chat allowed before.
        when (menuSlot.value.child?.configuration) {
            is MenuConfig.Message, is MenuConfig.Chat -> menuNavigation.dismiss()
            else -> Unit
        }
        if (!blocked) return
        when (sheetSlot.value.child?.instance) {
            is Sheet.EmojiPicker, is Sheet.Reactions -> sheetNavigation.dismiss()
            else -> Unit
        }
        when (val open = dialogSlot.value.child?.configuration) {
            is DialogConfig.Block -> dialogNavigation.dismiss()
            is DialogConfig.Delete -> if (open.allMine) dialogNavigation.dismiss()
            else -> Unit
        }
        panelNavigation.dismiss()
        recorderNavigation.dismiss()
        when (pageSlot.value.child?.instance) {
            is Page.Photos, is Page.File -> pageNavigation.dismiss()
            else -> Unit
        }
    }

    private fun page(config: PageConfig, context: ComponentContext): Page =
        when (config) {
            is PageConfig.Photos -> Page.Photos(photos(context, chat, config.picked, config.replyTo) { onPhotosOutput(config, it) })
            is PageConfig.File -> Page.File(sendFile(context, chat, config.picked, config.replyTo) { onSendFileOutput(config, it) })
            is PageConfig.Viewer -> {
                val state = store.state
                val peer = model.value.peer.name
                Page.Viewer(
                    viewer(context, chat, config.first, state.messages, state.uncovered, peer, can { it.canForward }, pageNavigation::dismiss),
                )
            }
        }

    private fun onPhotosOutput(config: PageConfig.Photos, output: PhotosComponent.Output) {
        pageNavigation.dismiss()
        when (output) {
            PhotosComponent.Output.Closed -> Unit
            PhotosComponent.Output.Sent -> store.accept(ChatStore.Intent.AttachmentSent(config.replyTo))
        }
    }

    private fun onSendFileOutput(config: PageConfig.File, output: SendFileComponent.Output) {
        pageNavigation.dismiss()
        when (output) {
            SendFileComponent.Output.Closed -> Unit
            SendFileComponent.Output.Sent -> store.accept(ChatStore.Intent.AttachmentSent(config.replyTo))
        }
    }

    /**
     * The author and link menus are drawn at their message: without it nothing is on screen, and Back would close nothing
     * visible. A message out of the window has no row either. The menu of somebody else's message in the Live area goes with it: they were
     * blocked.
     */
    private fun closeWithoutMessage(state: ChatStore.State) {
        if (!state.loaded) return
        val at = when (val open = menuSlot.value.child?.configuration) {
            is MenuConfig.Author -> open.key
            is MenuConfig.Link -> open.key
            is MenuConfig.Message -> if (open.author != null) open.key else return
            else -> return
        }
        if (state.messages.none { it.key.value == at }) menuNavigation.dismiss()
    }

    /** The text of an edit takes nothing with it, and a selection has the bar's actions only. */
    private fun ChatStore.State.attaches(): Boolean = can?.canAttach == true && editing == null && selection.isEmpty()

    private fun now(): Instant = Instant.fromEpochMilliseconds(wallClock.nowEpochMs())

    private fun selecting(): Boolean = store.state.selection.isNotEmpty()

    /** Null until the header is loaded: what depends on the kind waits for it, so Saved never acts as a private chat. */
    private fun kind(): ChatKind? = store.state.header?.kind

    /** What the chat's kind does not allow does nothing here either, whatever the screen offers (ADR-044 §12). */
    private fun can(what: (ChatCapabilities) -> Boolean): Boolean = store.state.can?.let(what) == true

    /** For a restored menu: the header is not loaded yet then. */
    private fun capabilities(saved: Boolean, live: Boolean, blocked: Boolean): ChatCapabilities = when {
        saved -> ChatKind.Saved
        live -> ChatKind.Live
        else -> ChatKind.Private("")
    }.capabilities.let { if (blocked) it.withoutPeer() else it }

    private fun menu(config: MenuConfig, context: ComponentContext): Menu =
        when (config) {
            is MenuConfig.Message -> {
                val key = MessageKey(config.key)
                val body = if (config.needsUpdate) ChatComponent.Body.NeedsUpdate else config.voiceMs?.let { ms ->
                    ChatComponent.Body.Voice(voiceClock(ms), config.voiceLevels, played = true, position = null, progress = null)
                } ?: config.fileName?.let { fileBody(it, config.fileBytes, config.text) }
                    ?: if (config.photo) ChatComponent.Body.Photos(emptyList(), config.text) else ChatComponent.Body.Text(config.text)
                val bubble = MessageMenuComponent.Bubble(body, config.time, config.mine)
                Menu.Message(
                    messageMenu(
                        context, bubble, config.reactions.toSet(), capabilities(config.saved, config.live, config.blocked).let { if (config.canForward) it else it.copy(canForward = false) }, config.notSent, config.canRetry, config.canEdit, config.fileHere,
                        author = config.author?.let { PeerName(config.authorNickname, it.code) },
                    ) { onMessageMenuOutput(key, it) },
                )
            }
            is MenuConfig.Chat -> Menu.Chat(
                chatMenu(
                    context, capabilities(config.saved, config.live, config.blocked), config.muted,
                    config.peer?.let { ChatMenuComponent.Peer(PeerName(config.nickname, it.code), config.blocked) }, ::onChatMenuOutput,
                ),
            )
            is MenuConfig.Author -> Menu.Author(
                MessageKey(config.key),
                authorMenu(context, PeerName(config.nickname, config.peer.code)) { onAuthorMenuOutput(config, it) },
            )
            is MenuConfig.Link -> Menu.Link(
                MessageKey(config.key),
                linkMenu(context, LinkMenuComponent.Model(config.text, config.url)) { output ->
                    menuNavigation.dismiss()
                    if (output == LinkMenuComponent.Output.Copied) ownNotices.tryEmit(Notice.Copied)
                },
            )
        }

    private fun sheet(config: SheetConfig, context: ComponentContext): Sheet =
        when (config) {
            is SheetConfig.Info ->
                Sheet.Info(messageInfo(context, chat, MessageKey(config.key), onDismissed = sheetNavigation::dismiss))
            is SheetConfig.SelectText -> Sheet.SelectText(selectText(context, chat, MessageKey(config.key), config.text, sheetNavigation::dismiss))
            is SheetConfig.EmojiPicker -> {
                val key = MessageKey(config.key)
                val mine = store.state.album(key).flatMapTo(HashSet()) { it.reactions.mine }
                Sheet.EmojiPicker(
                    emojiPicker(context, mine) { output ->
                        sheetNavigation.dismiss()
                        if (output is EmojiPickerComponent.Output.Toggled) {
                            store.accept(ChatStore.Intent.ToggleReaction(key, output.emoji))
                        }
                    },
                )
            }
            is SheetConfig.Reactions -> {
                val key = MessageKey(config.key)
                Sheet.Reactions(reactions(context, chat, key) { onReactionsOutput(key, it) })
            }
            is SheetConfig.Forward ->
                Sheet.Forward(forward(context, chat, config.keys.map(::MessageKey), ::onForwardOutput))
        }

    /** The sending goes on in ForwardSender, also without this chat, which then has nobody to tell how it ended. */
    private fun onForwardOutput(output: ForwardComponent.Output) {
        sheetNavigation.dismiss()
        if (output !is ForwardComponent.Output.Sent) return
        store.accept(ChatStore.Intent.ClearSelection)
        scope.launch { ownNotices.emit(output.result.await().toNotice()) }
    }

    private fun ForwardResult.toNotice(): Notice =
        if (asked > 0 && stored == asked) Notice.Forwarded(chats, toSavedOnly) else Notice.ForwardFailed(some = stored > 0, toSavedOnly)

    /** In the chat's list order; a selected one can be out of the window. */
    private fun messages(keys: Collection<MessageKey>): List<ChatMessage> = keys.mapNotNull(store.state::message).sortedBy { it.at }

    /** Texts and photos, in the chat's list order. */
    private fun openForward(keys: Collection<MessageKey>) {
        if (!can { it.canForward }) return
        val messages = messages(keys).filter(store.state::forwardable)
        if (messages.isEmpty()) return
        sheetNavigation.activate(SheetConfig.Forward(messages.map { it.key.value }))
    }

    /** Removing stays in the sheet (its rows follow the message) unless it was the last reaction. */
    private fun onReactionsOutput(key: MessageKey, output: ReactionsComponent.Output) {
        when (output) {
            ReactionsComponent.Output.Dismissed -> sheetNavigation.dismiss()
            ReactionsComponent.Output.AddReaction -> sheetNavigation.activate(SheetConfig.EmojiPicker(key.value))
            is ReactionsComponent.Output.Removed -> {
                val left = store.state.message(key)?.reactions
                if (left == null || left.peer.isEmpty() && left.mine == listOf(output.emoji)) sheetNavigation.dismiss()
                store.accept(ChatStore.Intent.ToggleReaction(key, output.emoji))
            }
        }
    }

    private fun panel(config: PanelConfig, context: ComponentContext): Panel =
        when (config) {
            PanelConfig.Emoji -> Panel.Emoji(emojiPanel(context, ::onEmojiPanelOutput))
            is PanelConfig.Attach -> Panel.Attach(attachPanel(context, config.items, panelNavigation::dismiss))
        }

    /** The text goes through the store like typing, so the draft, the byte counter and typing follow it. */
    private fun onEmojiPanelOutput(output: EmojiPanelComponent.Output) {
        val editing = store.state.editing
        val before = EmojiText.Edit(editing?.text ?: store.state.text, cursor)
        val after = when (output) {
            is EmojiPanelComponent.Output.Picked -> before.insert(output.emoji)
            EmojiPanelComponent.Output.Backspace -> before.deleteBackwards()
        }
        if (after.text != before.text) store.accept(ChatStore.Intent.ChangeText(after.text, editing?.key))
        cursor = after.cursor
    }

    private fun dialog(config: DialogConfig, context: ComponentContext): Dialog =
        when (config) {
            is DialogConfig.Delete -> {
                val keys = config.keys.map(::MessageKey)
                val peer = model.value.peer.name
                Dialog.DeleteMessages(
                    deleteMessages(context, keys.size, peer, forEveryoneOffered = config.allMine) { output ->
                        dialogNavigation.dismiss()
                        if (output is DeleteMessagesComponent.Output.Deleted) {
                            store.accept(ChatStore.Intent.Delete(keys, output.forEveryone))
                        }
                    },
                )
            }
            DialogConfig.ClearHistory -> Dialog.ClearHistory(
                clearHistory(context, model.value.peer.name) { output ->
                    dialogNavigation.dismiss()
                    if (output == ClearHistoryComponent.Output.Cleared) store.accept(ChatStore.Intent.ClearHistory)
                },
            )
            is DialogConfig.Block -> Dialog.Block(
                blockPeer(context, config.peer, config.nickname) { output ->
                    dialogNavigation.dismiss()
                    when (output) {
                        BlockPeerComponent.Output.Blocked ->
                            if (config.peer != store.state.header?.peer?.id) {
                                ownNotices.tryEmit(Notice.Blocked(config.peer, PeerName(config.nickname, config.peer.code)))
                            }
                        BlockPeerComponent.Output.NotSaved -> ownNotices.tryEmit(Notice.NotSaved)
                        BlockPeerComponent.Output.Cancelled -> Unit
                    }
                },
            )
        }

    /** Delete for everyone is offered only when every message is yours (and still here). */
    private fun openDelete(keys: Collection<MessageKey>) {
        if (!can { it.canDeleteMessages }) return
        val messages = messages(keys)
        if (messages.isEmpty()) return
        val forEveryone = can { it.canDeleteForEveryone } && messages.all { it.mine }
        dialogNavigation.activate(DialogConfig.Delete(messages.map { it.key.value }, allMine = forEveryone))
    }

    private fun onMessageMenuOutput(key: MessageKey, output: MessageMenuComponent.Output) {
        menuNavigation.dismiss()
        if (output is MessageMenuComponent.Output.ReactionToggled) {
            store.accept(ChatStore.Intent.ToggleReaction(key, output.reaction.emoji))
            return
        }
        if (output is MessageMenuComponent.Output.MoreReactions) {
            if (can { it.canReact }) sheetNavigation.activate(SheetConfig.EmojiPicker(key.value))
            return
        }
        if (output !is MessageMenuComponent.Output.ActionClicked) return
        when (output.action) {
            MessageMenuComponent.MessageAction.Info ->
                // Of an album, the photo whose status the bubble shows.
                if (can { it.hasDeliveryInfo }) sheetNavigation.activate(SheetConfig.Info((store.state.album(key).leastFar()?.key ?: key).value))
            MessageMenuComponent.MessageAction.SelectText -> store.state.album(key).captioned()?.let {
                sheetNavigation.activate(SheetConfig.SelectText(it.key.value, it.text))
            }
            MessageMenuComponent.MessageAction.Select -> onMessageLongPressed(key)
            MessageMenuComponent.MessageAction.Reply -> onMessageSwiped(key)
            MessageMenuComponent.MessageAction.SendAgain -> onSendAgainClicked(key)
            MessageMenuComponent.MessageAction.Delete -> openDelete(store.state.albumKeys(key))
            MessageMenuComponent.MessageAction.Forward -> openForward(store.state.albumKeys(key))
            MessageMenuComponent.MessageAction.Share -> onFileShareClicked(key)
            MessageMenuComponent.MessageAction.Save -> store.state.message(key)?.file?.let { file ->
                request(key) { FileRequest.Save(key, it, file.name) }
            }
            MessageMenuComponent.MessageAction.Edit -> edit(setOf(key))
            MessageMenuComponent.MessageAction.Block -> store.state.message(key)?.author?.let { openBlock(it.id, it.nickname) }
            // Copy: the UI has put the text on the clipboard.
            MessageMenuComponent.MessageAction.Copy -> ownNotices.tryEmit(Notice.Copied)
        }
    }

    /** Asked again here: the menu and the selection may have been open for long. */
    private fun edit(keys: Set<MessageKey>) {
        // The recorder has the composer's place, and its note would end up over the edit.
        if (recorderSlot.value.child != null) return
        val kind = kind() ?: return
        if (!can { it.canEdit }) return
        val message = store.state.editable(keys) ?: return
        if (message.canBeEdited(kind, now())) store.accept(ChatStore.Intent.StartEdit(message.key)) else ownNotices.tryEmit(Notice.TooOldToEdit)
    }

    private fun onAuthorMenuOutput(author: MenuConfig.Author, output: AuthorMenuComponent.Output) {
        menuNavigation.dismiss()
        when (output) {
            AuthorMenuComponent.Output.MessagePrivately -> store.accept(ChatStore.Intent.MessagePrivately(author.peer))
            AuthorMenuComponent.Output.Block -> openBlock(author.peer, author.nickname)
            AuthorMenuComponent.Output.Dismissed -> Unit
        }
    }

    private fun openBlock(peer: PeerId, nickname: String?) = dialogNavigation.activate(DialogConfig.Block(peer, nickname))

    private fun onChatMenuOutput(output: ChatMenuComponent.Output) {
        menuNavigation.dismiss()
        if (output !is ChatMenuComponent.Output.ItemClicked) return
        when (output.item) {
            ChatMenuComponent.ChatMenuItem.ViewProfile -> onOutput(Output.OpenProfile(chat))
            ChatMenuComponent.ChatMenuItem.Search -> if (can { it.canSearch }) store.accept(ChatStore.Intent.OpenSearch)
            ChatMenuComponent.ChatMenuItem.Mute -> store.accept(ChatStore.Intent.SetMuted(on = true))
            ChatMenuComponent.ChatMenuItem.Unmute -> store.accept(ChatStore.Intent.SetMuted(on = false))
            ChatMenuComponent.ChatMenuItem.ClearHistory ->
                if (can { it.canDelete && it.canDeleteMessages }) dialogNavigation.activate(DialogConfig.ClearHistory)
            ChatMenuComponent.ChatMenuItem.Block -> store.state.header?.peer?.let { openBlock(it.id, it.nickname) }
            ChatMenuComponent.ChatMenuItem.Unblock -> onUnblockClicked()
        }
    }

    override fun onBackClicked() = onOutput(Output.Back)

    override fun onListPlaced(move: Int) = store.accept(ChatStore.Intent.Placed(move))

    override fun onRowsShown(oldest: String, newest: String) =
        store.accept(ChatStore.Intent.Shown(MessageKey(oldest), MessageKey(newest)))

    override fun onListStands(item: String?, below: Int) =
        store.accept(ChatStore.Intent.Stands(item?.let { ChatPlace(MessageKey(it), below) }))

    override fun onDownClicked() = store.accept(ChatStore.Intent.GoDown)

    override fun onTitleClicked() {
        if (can { it.hasProfile }) onOutput(Output.OpenProfile(chat))
    }

    override fun onMoreClicked() {
        val kind = kind() ?: return
        if (!kind.capabilities.hasMenu) return
        val muted = store.state.header?.muted == true
        val peer = store.state.header?.peer
        menuNavigation.activate(
            MenuConfig.Chat(
                saved = kind == ChatKind.Saved, live = kind == ChatKind.Live, muted = muted,
                peer = peer?.id, nickname = peer?.nickname, blocked = store.state.blocked,
            ),
        )
    }

    override fun onAuthorClicked(key: MessageKey) {
        if (selecting() || !can { it.showsAuthors }) return
        val author = store.state.messages.firstOrNull { it.key == key }?.author ?: return
        menuNavigation.activate(MenuConfig.Author(key.value, author.id, author.nickname))
    }

    override fun onMessageClicked(key: MessageKey) {
        if (selecting()) {
            store.accept(ChatStore.Intent.ToggleSelection(key))
            return
        }
        val kind = kind() ?: return
        if (store.state.messages.none { it.key == key }) return
        val album = store.state.album(key)
        val message = album.first()
        val blocked = store.state.blocked
        val author = message.author?.takeUnless { message.mine }
        menuNavigation.activate(
            MenuConfig.Message(
                key = key.value,
                text = album.captions(),
                time = clockOf(message.at, zone),
                mine = message.mine,
                reactions = album.flatMap { it.reactions.mine }.distinct(),
                saved = kind == ChatKind.Saved,
                live = kind == ChatKind.Live,
                notSent = message.notSent,
                canRetry = !blocked && album.any { it.canGoAgain && canSendAgain(it.at, now()) },
                voiceMs = message.voice?.duration?.inWholeMilliseconds,
                voiceLevels = message.voice?.waveform?.map { it / 255f }.orEmpty(),
                needsUpdate = message.needsUpdate,
                canEdit = !blocked && recorderSlot.value.child == null && store.state.editable(setOf(key))?.canBeEdited(kind, now()) == true,
                photo = message.photo != null,
                fileName = message.file?.name,
                fileBytes = message.file?.size,
                fileHere = message.file?.state == FileState.Complete,
                canForward = album.any(store.state::forwardable),
                blocked = blocked,
                author = author?.id,
                authorNickname = author?.nickname,
            ),
        )
    }

    /** Telegram for Android: a long press selects the message (and toggles it while selecting). */
    override fun onMessageLongPressed(key: MessageKey) {
        if (can { it.canSelect }) store.accept(ChatStore.Intent.ToggleSelection(key))
    }

    override fun onLinkLongPressed(key: MessageKey, text: String, url: String) {
        if (!selecting()) menuNavigation.activate(MenuConfig.Link(key.value, text, url))
    }

    override fun onMessageSwiped(key: MessageKey) {
        if (!selecting() && can { it.canReply }) store.accept(ChatStore.Intent.StartReply(key))
    }

    /** [key] is the reply; its quote names the original. */
    override fun onQuoteClicked(key: MessageKey) {
        val original = store.state.album(key).firstNotNullOfOrNull { it.replyTo }?.key ?: return
        store.accept(ChatStore.Intent.ShowOriginal(reply = key, original))
    }

    /** The store checks that the chat has reactions, for every way in. */
    override fun onReactionClicked(key: MessageKey, emoji: String) = store.accept(ChatStore.Intent.ToggleReaction(key, emoji))

    override fun onMoreReactionsClicked(key: MessageKey) {
        if (!selecting() && can { it.canReact }) sheetNavigation.activate(SheetConfig.Reactions((store.state.reacted(key)?.key ?: key).value))
    }

    override fun onSendAgainClicked(key: MessageKey) {
        if (!selecting()) store.state.albumKeys(key).forEach { store.accept(ChatStore.Intent.SendAgain(it)) }
    }

    override fun onTextChanged(text: String, edited: MessageKey?) {
        if (edited == store.state.editing?.key) cursor = null
        store.accept(ChatStore.Intent.ChangeText(text, edited))
    }

    override fun onCursorChanged(start: Int, end: Int, edited: MessageKey?) {
        if (edited == store.state.editing?.key) cursor = start..end
    }

    override fun onEmojiPanelClicked() {
        if (panelSlot.value.child?.instance is Panel.Emoji) panelNavigation.dismiss() else if (!store.state.blocked) panelNavigation.activate(PanelConfig.Emoji)
    }

    override fun onComposerFocused() = panelNavigation.dismiss()

    override fun onSendClicked() {
        // Send comes where the check mark was: a second tap on that would send a draft that may not be finished.
        if (sendPause?.isActive != true) store.accept(ChatStore.Intent.Send)
    }

    override fun onGreetingClicked() = store.accept(ChatStore.Intent.Greet)

    override fun onAttachClicked(items: List<AttachPanelComponent.Item>) {
        when {
            panelSlot.value.child?.instance is Panel.Attach -> panelNavigation.dismiss()
            store.state.attaches() -> panelNavigation.activate(PanelConfig.Attach(items))
        }
    }

    override fun onCameraUnavailable() {
        ownNotices.tryEmit(Notice.CameraUnavailable)
    }

    /** Asked again here: the picker may have been open for long. What is not taken is discarded. */
    override fun onPhotosPicked(photos: List<PickedPhoto>) {
        if (photos.isEmpty()) return
        if (store.state.header == null) {
            early.forEach(PickedPhoto::discard)
            early = photos
            return
        }
        if (!takesAttachment()) {
            photos.forEach(PickedPhoto::discard)
            return
        }
        panelNavigation.dismiss()
        pageNavigation.activate(PageConfig.Photos(photos, store.state.replyTo))
    }

    /** An open page keeps what it has, and its caption. */
    private fun takesAttachment(): Boolean {
        val page = pageSlot.value.child?.instance
        return can { it.canAttach } && store.state.editing == null && page !is Page.Photos && page !is Page.File
    }

    override fun onFilePicked(file: PickedFile) {
        if (store.state.header == null) {
            earlyFile = file
            return
        }
        if (!takesAttachment()) return
        panelNavigation.dismiss()
        pageNavigation.activate(PageConfig.File(file, store.state.replyTo))
    }

    override fun onMicPressed() = openRecorder(handsFree = false)

    override fun onMicClicked() = openRecorder(handsFree = true)

    /** Only where the chat sends voice: a playing note stops, and the recorder takes the composer row. */
    private fun openRecorder(handsFree: Boolean) {
        if (selecting() || store.state.editing != null || !can { it.sendsVoice } || recorderSlot.value.child != null) return
        store.accept(ChatStore.Intent.StopVoice)
        panelNavigation.dismiss()
        recorderNavigation.activate(RecorderConfig(handsFree))
    }

    private fun onRecorderOutput(output: VoiceRecorderComponent.Output) {
        recorderNavigation.dismiss()
        when (output) {
            // From here the store owns the file and deletes it once the note is stored or refused.
            is VoiceRecorderComponent.Output.Sent -> store.accept(ChatStore.Intent.SendVoice(output.file))
            VoiceRecorderComponent.Output.Cancelled -> Unit
            VoiceRecorderComponent.Output.TooShort -> ownNotices.tryEmit(Notice.HoldToRecord)
            is VoiceRecorderComponent.Output.Unavailable -> ownNotices.tryEmit(Notice.VoiceUnavailable(output.reason))
        }
    }

    /** A note does not play while the recorder is open: the recorder has the audio. */
    override fun onVoiceClicked(key: MessageKey) {
        if (selecting()) {
            store.accept(ChatStore.Intent.ToggleSelection(key))
            return
        }
        if (recorderSlot.value.child != null) return
        store.accept(ChatStore.Intent.ToggleVoice(key))
    }

    override fun onPhotoClicked(key: MessageKey) {
        when {
            selecting() -> store.accept(ChatStore.Intent.ToggleSelection(key))
            store.state.covered(store.state.album(key)) -> store.accept(ChatStore.Intent.Uncover(key))
            store.state.message(key)?.photo?.state == PhotoState.Complete -> {
                panelNavigation.dismiss()
                pageNavigation.activate(PageConfig.Viewer(key))
            }
        }
    }

    override fun onFileClicked(key: MessageKey) {
        if (selecting()) {
            store.accept(ChatStore.Intent.ToggleSelection(key))
            return
        }
        when (tapOn(key)) {
            FileTap.Download -> store.accept(ChatStore.Intent.AcceptFile(key))
            FileTap.Open -> request(key) { FileRequest.Open(key, it) }
            null -> Unit
        }
    }

    private fun tapOn(key: MessageKey): FileTap? {
        val message = store.state.message(key) ?: return null
        return fileBody(message, message.file ?: return null, store.state.blocked).tap
    }

    override fun onFileCancelClicked(key: MessageKey) {
        if (!selecting()) store.accept(ChatStore.Intent.CancelFile(key))
    }

    override fun onFileNotOpened(key: MessageKey) {
        ownNotices.tryEmit(Notice.NoAppForFile(key))
    }

    override fun onFileShareClicked(key: MessageKey) = request(key) { FileRequest.Share(key, it) }

    /** Makes the readable copy, then asks the UI. A second tap while that runs would open a second screen. */
    private fun request(key: MessageKey, make: (path: String) -> FileRequest) {
        if (requesting?.isActive == true) return
        requesting = scope.launch {
            val path = files.copy(chat, key)
            if (path == null) ownNotices.emit(Notice.FileUnreadable) else _fileRequests.emit(make(path))
            delay(SCREEN_PAUSE_MS)
        }
    }

    override fun onFilePlaceChosen(key: MessageKey, place: FilePlace) {
        val saving = files.save(chat, key, place)
        scope.launch { ownNotices.emit(if (saving.await()) Notice.FileSaved else Notice.FileNotSaved) }
    }

    override suspend fun photo(key: MessageKey): ByteArray? {
        if (store.state.covered(store.state.album(key))) return null
        storing(onNotStored = { return null }) { return chats.photoContent(chat, key) }
        return null
    }

    override fun onReplyCancelled() = store.accept(ChatStore.Intent.CancelReply)

    override fun onEditCancelled() = store.accept(ChatStore.Intent.CancelEdit)

    override fun onEditedMessageClicked() = store.accept(ChatStore.Intent.ShowEdited)

    override fun onUnblockClicked() {
        store.state.header?.peer?.let { store.accept(ChatStore.Intent.Unblock(it.id)) }
    }

    override fun onUndoBlockClicked(peer: PeerId) = store.accept(ChatStore.Intent.Unblock(peer))

    override fun onSelectionCancelled() = store.accept(ChatStore.Intent.ClearSelection)

    override fun onSelectionActionClicked(action: SelectionAction) {
        when (action) {
            // The UI has put Selection.copyText on the clipboard.
            SelectionAction.Copy -> {
                store.accept(ChatStore.Intent.ClearSelection)
                ownNotices.tryEmit(Notice.Copied)
            }
            SelectionAction.Edit -> edit(store.state.selection)
            SelectionAction.Delete -> openDelete(store.state.selection)
            SelectionAction.Forward -> openForward(store.state.selection)
        }
    }

    override fun onSearchQueryChanged(query: String) = store.accept(ChatStore.Intent.ChangeQuery(query))

    override fun onSearchOlderClicked() = store.accept(ChatStore.Intent.SearchOlder)

    override fun onSearchNewerClicked() = store.accept(ChatStore.Intent.SearchNewer)

    override fun onSearchClosed() = store.accept(ChatStore.Intent.CloseSearch)

    /**
     * Saved with the app's state, so it names the kind and not what the kind can do: Essenty's Json rejects a field it
     * does not know, and a restored menu follows the capabilities of the build that restores it.
     */
    @Serializable
    private sealed interface MenuConfig {
        /** A snapshot of the pressed message, so the menu survives a config change as it was opened. */
        @Serializable
        data class Message(
            val key: String,
            val text: String,
            val time: String,
            val mine: Boolean,
            /** Your reactions when the menu opened. */
            val reactions: List<String> = emptyList(),
            val saved: Boolean = false,
            val live: Boolean = false,
            /** Nobody took it when the menu opened: Send again, and no Reply. */
            val notSent: Boolean = false,
            /** Failed when the menu opened, and not too old to send again: Send again. */
            val canRetry: Boolean = false,
            /** A voice message's length; null for a text. The menu shows the note's bubble, not its empty text. */
            val voiceMs: Long? = null,
            val voiceLevels: List<Float> = emptyList(),
            /** Content this build cannot open: the menu shows "Update bitMessages", with no Copy or Forward. */
            val needsUpdate: Boolean = false,
            /** Yours and not too old when the menu opened. */
            val canEdit: Boolean = false,
            /** A photo or an album; [text] is the caption. */
            val photo: Boolean = false,
            /** A file's; [text] is the caption. */
            val fileName: String? = null,
            val fileBytes: Long? = null,
            /** It is here whole: Share and Save. */
            val fileHere: Boolean = false,
            /** False for photos that are not here yet or covered, and for files. */
            val canForward: Boolean = true,
            /** The peer of the chat was blocked when the menu opened. */
            val blocked: Boolean = false,
            /** Somebody else who wrote it where several people write. */
            val author: PeerId? = null,
            val authorNickname: String? = null,
        ) : MenuConfig

        @Serializable
        /** [muted] and [blocked]: as the chat was when the menu opened, so Unmute and Unblock show in place of Mute and Block. */
        data class Chat(
            val saved: Boolean = false,
            val live: Boolean = false,
            val muted: Boolean = false,
            /** Of a private chat, once they are known. */
            val peer: PeerId? = null,
            val nickname: String? = null,
            val blocked: Boolean = false,
        ) : MenuConfig

        /** Who wrote the message [key], as named when the menu opened. */
        @Serializable
        data class Author(val key: String, val peer: PeerId, val nickname: String?) : MenuConfig

        /** A link in the message [key]. */
        @Serializable
        data class Link(val key: String, val text: String, val url: String) : MenuConfig
    }

    private sealed interface PageConfig {
        class Photos(val picked: List<PickedPhoto>, val replyTo: MessageKey?) : PageConfig

        class File(val picked: PickedFile, val replyTo: MessageKey?) : PageConfig

        data class Viewer(val first: MessageKey) : PageConfig
    }

    private data class RecorderConfig(val handsFree: Boolean)

    @Serializable
    private sealed interface PanelConfig {
        @Serializable
        data object Emoji : PanelConfig

        @Serializable
        data class Attach(val items: List<AttachPanelComponent.Item>) : PanelConfig
    }

    @Serializable
    private sealed interface DialogConfig {
        @Serializable
        data class Delete(val keys: List<String>, val allMine: Boolean) : DialogConfig

        @Serializable
        data object ClearHistory : DialogConfig

        @Serializable
        data class Block(val peer: PeerId, val nickname: String?) : DialogConfig
    }

    @Serializable
    private sealed interface SheetConfig {
        @Serializable
        data class Info(val key: String) : SheetConfig

        /** The [text] of the message [key]. */
        @Serializable
        data class SelectText(val key: String, val text: String) : SheetConfig

        @Serializable
        data class EmojiPicker(val key: String) : SheetConfig

        @Serializable
        data class Reactions(val key: String) : SheetConfig

        /** The messages to forward, in list order. */
        @Serializable
        data class Forward(val keys: List<String>) : SheetConfig
    }
}

/** Two taps in a row are over by then, and somebody who means to send does not wait for it. */
private const val SEND_PAUSE_MS = 500L

/** The app is behind the system's screen by then. */
private const val SCREEN_PAUSE_MS = 700L

@Inject
internal class DefaultChatComponentFactory(
    private val storeFactory: ChatStoreFactory,
    private val chats: ChatRepository,
    private val wallClock: WallClock,
    private val messageMenu: MessageMenuComponent.Factory,
    private val chatMenu: ChatMenuComponent.Factory,
    private val authorMenu: AuthorMenuComponent.Factory,
    private val linkMenu: LinkMenuComponent.Factory,
    private val messageInfo: MessageInfoComponent.Factory,
    private val selectText: SelectTextComponent.Factory,
    private val emojiPicker: EmojiPickerComponent.Factory,
    private val emojiPanel: EmojiPanelComponent.Factory,
    private val attachPanel: AttachPanelComponent.Factory,
    private val reactions: ReactionsComponent.Factory,
    private val deleteMessages: DeleteMessagesComponent.Factory,
    private val clearHistory: ClearHistoryComponent.Factory,
    private val forward: ForwardComponent.Factory,
    private val recorder: VoiceRecorderComponent.Factory,
    private val photos: PhotosComponent.Factory,
    private val viewer: PhotoViewerComponent.Factory,
    private val sendFile: SendFileComponent.Factory,
    private val files: ChatFiles,
    private val blockPeer: BlockPeerComponent.Factory,
) : ChatComponent.Factory {
    override fun invoke(componentContext: ComponentContext, chat: ChatId, onOutput: (Output) -> Unit): ChatComponent =
        DefaultChatComponent(
            componentContext, storeFactory, chats, wallClock, messageMenu, chatMenu, authorMenu, linkMenu, messageInfo, selectText, emojiPicker, emojiPanel, attachPanel, reactions,
            deleteMessages, clearHistory, forward, recorder, photos, viewer, sendFile, files, blockPeer,
            chat,
            onOutput,
        )
}
