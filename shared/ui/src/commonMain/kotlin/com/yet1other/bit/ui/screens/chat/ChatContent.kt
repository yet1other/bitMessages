package com.yet1other.bit.ui.screens.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.photo.PhotoLimits
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.ChatComponent.Dialog
import com.yet1other.bit.feature.chat.ChatComponent.FileRequest
import com.yet1other.bit.feature.chat.ChatComponent.Item
import com.yet1other.bit.feature.chat.ChatComponent.Menu
import com.yet1other.bit.feature.chat.ChatComponent.Model
import com.yet1other.bit.feature.chat.ChatComponent.Notice
import com.yet1other.bit.feature.chat.ChatComponent.Page
import com.yet1other.bit.feature.chat.ChatComponent.Panel
import com.yet1other.bit.feature.chat.ChatComponent.Search
import com.yet1other.bit.feature.chat.ChatComponent.Selection
import com.yet1other.bit.feature.chat.ChatComponent.SelectionAction
import com.yet1other.bit.feature.chat.ChatComponent.Sheet
import com.yet1other.bit.feature.chat.DayLabel
import com.yet1other.bit.feature.chat.PreviewChatComponent
import com.yet1other.bit.feature.chat.panel.attach.AttachPanelComponent.Item as AttachItem
import com.yet1other.bit.resources.*
import com.yet1other.bit.resources.chat_message_gone
import com.yet1other.bit.resources.common_not_saved
import com.yet1other.bit.resources.outbox_send_again_failed
import com.yet1other.bit.resources.outbox_send_again_too_old
import com.yet1other.bit.ui.common.AppMotion
import com.yet1other.bit.ui.common.AppPageSlot
import com.yet1other.bit.ui.common.ChatWallpaper
import com.yet1other.bit.ui.common.CircleIconButton
import com.yet1other.bit.ui.common.FloatingBarDefaults
import com.yet1other.bit.ui.common.LocalChatBackground
import com.yet1other.bit.ui.common.frostedBar
import com.yet1other.bit.ui.common.peerNameText
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.common.rememberFileOpener
import com.yet1other.bit.ui.common.rememberFilePicker
import com.yet1other.bit.ui.common.rememberFileSaver
import com.yet1other.bit.ui.common.rememberPhotoCamera
import com.yet1other.bit.ui.common.rememberPhotoClipboard
import com.yet1other.bit.ui.common.rememberPhotoPicker
import com.yet1other.bit.ui.common.rememberShare
import com.yet1other.bit.ui.common.systemShowsCopiedNotice
import com.yet1other.bit.ui.screens.block.BlockPeerDialog
import com.yet1other.bit.ui.screens.chat.component.AttachPanel
import com.yet1other.bit.ui.screens.chat.component.BelowComposer
import com.yet1other.bit.ui.screens.chat.component.BelowComposerState
import com.yet1other.bit.ui.screens.chat.component.BlockedComposer
import com.yet1other.bit.ui.screens.chat.component.ChatComposer
import com.yet1other.bit.ui.screens.chat.component.ChatEmpty
import com.yet1other.bit.ui.screens.chat.component.ChatSearchBar
import com.yet1other.bit.ui.screens.chat.component.ChatTopBar
import com.yet1other.bit.ui.screens.chat.component.ComposerPlace
import com.yet1other.bit.ui.screens.chat.component.DaySeparator
import com.yet1other.bit.ui.screens.chat.component.EmojiPanel
import com.yet1other.bit.ui.screens.chat.component.FloatingDayPill
import com.yet1other.bit.ui.screens.chat.component.MessageRow
import com.yet1other.bit.ui.screens.chat.component.NewMessagesDivider
import com.yet1other.bit.ui.screens.chat.component.NoPeersBanner
import com.yet1other.bit.ui.screens.chat.component.SelectionBar
import com.yet1other.bit.ui.screens.chat.component.SystemRow
import com.yet1other.bit.ui.screens.chat.component.TypingBubble
import com.yet1other.bit.ui.screens.chat.component.chatPlace
import com.yet1other.bit.ui.screens.chat.component.composerWords
import com.yet1other.bit.ui.screens.chat.component.emptyWords
import com.yet1other.bit.ui.screens.chat.component.textFailedWords
import com.yet1other.bit.ui.screens.chat.component.voiceFailedWords
import com.yet1other.bit.ui.screens.chat.dialog.clear.ClearHistoryDialog
import com.yet1other.bit.ui.screens.chat.dialog.delete.DeleteMessagesDialog
import com.yet1other.bit.ui.screens.chat.menu.author.AuthorMenu
import com.yet1other.bit.ui.screens.chat.menu.chat.ChatMenu
import com.yet1other.bit.ui.screens.chat.menu.link.LinkMenu
import com.yet1other.bit.ui.screens.chat.menu.message.MessageMenu
import com.yet1other.bit.ui.screens.chat.photo.LocalPhotoPictures
import com.yet1other.bit.ui.screens.chat.photo.PhotoPictures
import com.yet1other.bit.ui.screens.chat.photos.PhotosContent
import com.yet1other.bit.ui.screens.chat.sendfile.SendFileContent
import com.yet1other.bit.ui.screens.chat.sheet.attach.AttachSheet
import com.yet1other.bit.ui.screens.chat.sheet.emoji.EmojiPickerSheet
import com.yet1other.bit.ui.screens.chat.sheet.forward.ForwardSheet
import com.yet1other.bit.ui.screens.chat.sheet.info.MessageInfoSheet
import com.yet1other.bit.ui.screens.chat.sheet.reactions.ReactionsSheet
import com.yet1other.bit.ui.screens.chat.sheet.text.SelectTextSheet
import com.yet1other.bit.ui.screens.chat.viewer.PhotoViewerContent
import com.yet1other.bit.ui.screens.chat.voice.VoiceRecorder
import com.yet1other.bit.ui.screens.chat.voice.message
import com.yet1other.bit.ui.screens.chat.voice.rememberVoiceHoldState
import com.yet1other.bit.ui.screens.chat.voice.voiceHoldStart
import com.yet1other.bit.ui.screens.chat.voice.voiceHoldTracking
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * C3 private conversation (Chat.dc.html and its boards). Edge to edge: the floating top bar (or the selection
 * bar) and the floating composer (or the voice recorder, or "You blocked Sam") sit over the list, which runs
 * from the composer up. Overlays come from the component's slots: the message menu over everything, the chat
 * menu under More, sheets and the delete dialog in their own windows.
 *
 * [showBack]: false when the chat is shown next to the list, which stays reachable.
 */
@Composable
fun ChatContent(component: ChatComponent, modifier: Modifier = Modifier, showBack: Boolean = true) {
    val model by component.model.subscribeAsState()
    val menuSlot by component.menuSlot.subscribeAsState()
    val sheetSlot by component.sheetSlot.subscribeAsState()
    val dialogSlot by component.dialogSlot.subscribeAsState()
    val recorderSlot by component.recorderSlot.subscribeAsState()
    val panelSlot by component.panelSlot.subscribeAsState()
    val panel = panelSlot.child?.instance
    val belowComposer = remember { BelowComposerState() }

    val pickPhotos = rememberPhotoPicker(PhotoLimits.MAX_ALBUM, component::onPhotosPicked)
    val takePhoto = rememberPhotoCamera(onTaken = { component.onPhotosPicked(listOf(it)) }, onUnavailable = component::onCameraUnavailable)
    val pickFile = rememberFilePicker(component::onFilePicked)
    val photoClipboard = rememberPhotoClipboard()
    val attachItems = {
        listOfNotNull(AttachItem.Photos, AttachItem.Camera.takeIf { takePhoto != null }, AttachItem.File, AttachItem.Paste.takeIf { photoClipboard.hasPhotos() })
    }
    // A picture may be copied in another app while the section is open. Android shows the clipboard to a window with the focus only.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused, panel) {
        if (windowFocused) (panel as? Panel.Attach)?.component?.onItemsChanged(attachItems())
    }
    val pictures = remember(component) { PhotoPictures(read = component::photo) }

    val motion = rememberAppMotion()
    val listState = rememberChatListState(remember(model.items) { model.items.asReversed() }, typingLead(model), model.hasNewer)
    val holdState = rememberVoiceHoldState()
    val haptics = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val peerName = peerNameText(model.peer.name)
    val authorMenu = menuSlot.child?.instance as? Menu.Author
    val linkMenu = menuSlot.child?.instance as? Menu.Link

    // The message menu sits next to the tapped bubble: its bounds in this screen's coordinates.
    val root = remember { CoordinatesHolder() }
    var menuAnchor by remember { mutableStateOf<Rect?>(null) }
    var menuAnchorJoined by remember { mutableStateOf(false) }
    var menuTap by remember { mutableStateOf<Offset?>(null) }
    val messageMenu = menuSlot.child?.instance as? Menu.Message

    // Telegram-style frosted bars: the messages scroll under the top bar (with the status bar) and under the
    // composer (with the navigation bar), blurred.
    val hazeState = rememberHazeState()
    val barColor = MaterialTheme.colorScheme.surface

    // One-off notices (why a reaction was refused) as a short snackbar above the composer.
    val snackbarHostState = remember { SnackbarHostState() }
    NoticeEffect(component, snackbarHostState)
    FileRequestEffect(component)

    AppPageSlot(
        slot = component.pageSlot,
        backHandler = component.backHandler,
        onBack = { page ->
            when (page) {
                is Page.Photos -> page.component.onCloseClicked()
                is Page.File -> page.component.onCloseClicked()
                is Page.Viewer -> page.component.onCloseClicked()
            }
        },
        page = { page ->
            when (page) {
                is Page.Photos -> PhotosContent(page.component)
                is Page.File -> SendFileContent(page.component)
                is Page.Viewer -> PhotoViewerContent(page.component)
            }
        },
        modifier = modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize().onGloballyPositioned { root.coordinates = it }) {
            Scaffold(
                // Under the message menu the screen is hidden from screen readers: the menu is the whole screen.
                modifier = if (messageMenu != null) Modifier.clearAndSetSemantics { } else Modifier,
                containerColor = MaterialTheme.colorScheme.surface,
                // The floating bars pad for the system bars, cutouts and keyboard themselves.
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                        snackbar = { data -> ChatSnackbar(data) },
                    )
                },
                topBar = {
                    Column(Modifier.fillMaxWidth().frostedBar(hazeState, barColor)) {
                        // Selection mode wins over the search, which wins over the top bar.
                        AnimatedContent(
                            targetState = model.selection ?: model.search,
                            contentKey = { bar -> bar?.let { it::class } },
                            transitionSpec = { motion.fadeEnter() togetherWith motion.fadeExit() },
                        ) { bar ->
                            when (bar) {
                                is Selection -> SelectionBar(
                                    selection = bar,
                                    onCancelClick = component::onSelectionCancelled,
                                    onActionClick = { action ->
                                        if (action == SelectionAction.Copy) clipboard.setText(AnnotatedString(bar.copyText))
                                        component.onSelectionActionClicked(action)
                                    },
                                )
                                is Search -> ChatSearchBar(
                                    search = bar,
                                    onQueryChange = component::onSearchQueryChanged,
                                    onOlderClick = component::onSearchOlderClicked,
                                    onNewerClick = component::onSearchNewerClicked,
                                    onCloseClick = component::onSearchClosed,
                                )
                                else -> ChatTopBar(
                                    peer = model.peer,
                                    reach = model.reach,
                                    typing = model.typing,
                                    transport = model.transport,
                                    place = chatPlace(model),
                                    showMore = model.hasMenu,
                                    showBack = showBack,
                                    onBackClick = component::onBackClicked,
                                    onTitleClick = component::onTitleClicked,
                                    onMoreClick = component::onMoreClicked,
                                    // U3's chat menu is a dropdown: it anchors to the More button.
                                    moreMenu = {
                                        (menuSlot.child?.instance as? Menu.Chat)?.let { chatMenu ->
                                            key(chatMenu) { ChatMenu(chatMenu.component) }
                                        }
                                    },
                                )
                            }
                        }
                        AnimatedVisibility(
                            visible = model.noPeers,
                            enter = motion.fadeEnter(),
                            exit = motion.fadeExit(),
                        ) {
                            NoPeersBanner(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)))
                        }
                    }
                },
                bottomBar = {
                    // The mic marks the finger; this box keeps following it after the recorder replaces the composer.
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .frostedBar(hazeState, barColor)
                            .voiceHoldTracking(holdState, haptics, rtl) { component.recorderSlot.value.child?.instance },
                    ) {
                        val recorder = recorderSlot.child?.instance
                        val words = composerWords(model.kind, model.composer, peerName)
                        when {
                            model.composer.blocked -> BlockedComposer(peerName, component::onUnblockClicked)
                            recorder != null -> key(recorder) { VoiceRecorder(recorder, words.sendVoice, words.reviewVoice, holdState = holdState) }
                            else -> Column {
                                // An edit closes the attach section by itself, and its keyboard is on the way: the composer waits there.
                                val editing = model.composer.editing != null
                                remember(editing) { if (editing && panel == null && belowComposer.open) belowComposer.awaitKeyboard() }
                                // Whom the text would go to, and whether that is allowed, is not known yet.
                                if (model.kind == null) ComposerPlace() else ChatComposer(
                                    composer = model.composer,
                                    words = words,
                                    peerName = peerName,
                                    onTextChange = component::onTextChanged,
                                    onSendClick = component::onSendClicked,
                                    onAttachClick = {
                                        if (component.panelSlot.value.child?.instance is Panel.Attach) belowComposer.awaitKeyboard()
                                        component.onAttachClicked(attachItems())
                                    },
                                    onMicClick = component::onMicClicked,
                                    onReplyCancel = component::onReplyCancelled,
                                    onEditCancel = component::onEditCancelled,
                                    onEditedClick = component::onEditedMessageClicked,
                                    micModifier = Modifier.voiceHoldStart(holdState, component::onMicPressed),
                                    emojiOpen = panel is Panel.Emoji,
                                    attachOpen = panel is Panel.Attach,
                                    // The section's room waits for the keyboard that replaces it.
                                    onEmojiClick = {
                                        if (component.panelSlot.value.child?.instance is Panel.Emoji) belowComposer.awaitKeyboard()
                                        component.onEmojiPanelClicked()
                                    },
                                    onFocused = {
                                        if (component.panelSlot.value.child != null) belowComposer.awaitKeyboard()
                                        component.onComposerFocused()
                                    },
                                    onCursorChange = component::onCursorChanged,
                                    // BelowComposer takes the bottom insets.
                                    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                                )
                                BelowComposer(
                                    state = belowComposer,
                                    motion = motion,
                                    panel = panel?.let {
                                        {
                                            key(panel) {
                                                when (panel) {
                                                    is Panel.Emoji -> EmojiPanel(panel.component)
                                                    is Panel.Attach -> AttachPanel(
                                                        panel.component,
                                                        onItemClick = { item ->
                                                            when (item) {
                                                                AttachItem.Photos -> pickPhotos()
                                                                AttachItem.Camera -> takePhoto?.invoke()
                                                                AttachItem.File -> pickFile()
                                                                AttachItem.Paste -> component.onPhotosPicked(photoClipboard.photos())
                                                            }
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                },
            ) { padding ->
                val background = LocalChatBackground.current
                if (model.items.isEmpty()) {
                    Box(Modifier.fillMaxSize()) {
                        ChatWallpaper(background, Modifier.matchParentSize())
                        if (model.loaded) ChatEmpty(
                            words = emptyWords(model),
                            greeting = model.greeting,
                            onGreetingClick = component::onGreetingClicked,
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
                        )
                    }
                } else {
                    Box(Modifier.fillMaxSize()) {
                        // The bars frost the background with the messages.
                        Box(Modifier.matchParentSize().hazeSource(hazeState)) {
                            ChatWallpaper(background, Modifier.matchParentSize())
                            CompositionLocalProvider(LocalPhotoPictures provides pictures) {
                                MessageList(
                                    model = model,
                                    peerName = peerName,
                                    listState = listState,
                                    barPadding = padding,
                                    motion = motion,
                                    component = component,
                                    authorMenu = authorMenu,
                                    linkMenu = linkMenu,
                                    onMessageTap = { key, coordinates, tap ->
                                        val screen = root.coordinates
                                        if (coordinates != null && coordinates.isAttached && screen != null && screen.isAttached) {
                                            menuAnchor = screen.localBoundingBoxOf(coordinates, clipBounds = false)
                                            menuTap = tap?.let { screen.localPositionOf(coordinates, it) }
                                        } else {
                                            menuAnchor = null
                                            menuTap = null
                                        }
                                        menuAnchorJoined = model.items.any { it is Item.Message && it.key == key && it.joined }
                                        component.onMessageClicked(key)
                                    },
                                )
                            }
                        }
                        FloatingDay(
                            listState = listState,
                            items = model.items,
                            lead = typingLead(model),
                            motion = motion,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(BarPadding(padding, bottom = null))
                                .padding(top = 8.dp),
                        )
                        ScrollDown(
                            listState = listState,
                            hasNewer = model.hasNewer,
                            unread = model.unreadBelow,
                            onClick = component::onDownClicked,
                            lead = typingLead(model),
                            motion = motion,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(BarPadding(padding, top = null))
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                .padding(FloatingBarDefaults.BarPadding),
                        )
                    }
                }
            }

            messageMenu?.let { menu ->
                key(menu) { MessageMenu(menu.component, anchor = menuAnchor, anchorJoined = menuAnchorJoined, tap = menuTap) }
            }
    }
    }

    // Sheets and the dialog open their own windows; a new child gets a fresh sheet state.
    when (val sheet = sheetSlot.child?.instance) {
        is Sheet.Info -> key(sheet) { MessageInfoSheet(sheet.component) }
        is Sheet.SelectText -> key(sheet) { SelectTextSheet(sheet.component) }
        is Sheet.EmojiPicker -> key(sheet) { EmojiPickerSheet(sheet.component) }
        is Sheet.Reactions -> key(sheet) { ReactionsSheet(sheet.component) }
        is Sheet.Attach -> key(sheet) { AttachSheet(sheet.component) }
        is Sheet.Forward -> key(sheet) { ForwardSheet(sheet.component) }
        null -> Unit
    }
    when (val dialog = dialogSlot.child?.instance) {
        is Dialog.DeleteMessages -> key(dialog) { DeleteMessagesDialog(dialog.component) }
        is Dialog.ClearHistory -> key(dialog) { ClearHistoryDialog(dialog.component) }
        is Dialog.Block -> key(dialog) { BlockPeerDialog(dialog.component) }
        null -> Unit
    }
}

/**
 * Shows each of the component's notices once, as a short snackbar. A notice that comes while one is showing is
 * dropped, so repeated taps do not queue up several; only a failed send, Forward or Delete takes its place. The Material host
 * announces it politely to screen readers and keeps it longer while one is on. "Copied" is left to the system where it shows its own ([systemShowsCopiedNotice]).
 */
@Composable
private fun NoticeEffect(component: ChatComponent, hostState: SnackbarHostState) {
    LaunchedEffect(component, hostState) {
        var showing: Job? = null
        component.notices.collect { notice ->
            if (notice is Notice.Copied && systemShowsCopiedNotice) return@collect
            if (showing?.isActive == true) {
                if (notice !is Notice.NotSaved && notice !is Notice.ForwardFailed && notice !is Notice.DeleteFailed && notice !is Notice.SendFailed && notice !is Notice.GreetingFailed &&
                    notice !is Notice.SendAgainFailed && notice !is Notice.TooOldToSendAgain && notice !is Notice.NoPrivateChat && notice !is Notice.VoiceSendFailed && notice !is Notice.VoiceUnavailable &&
                    notice !is Notice.HoldToRecord && notice !is Notice.TooOldToEdit && notice !is Notice.MessageGone && notice !is Notice.CameraUnavailable &&
                    notice !is Notice.NoAppForFile && notice !is Notice.FileUnreadable && notice !is Notice.FileSaved && notice !is Notice.FileNotSaved && notice !is Notice.Blocked
                ) return@collect
                showing?.cancel()
            }
            val message = when (notice) {
                is Notice.ReactionLimit -> getPluralString(Res.plurals.chat_reaction_limit, notice.max, notice.max)
                Notice.NotSaved -> getString(Res.string.common_not_saved)
                Notice.ReactionFailed -> getString(Res.string.chat_reaction_failed)
                Notice.DeleteFailed -> getString(Res.string.chat_delete_failed)
                Notice.SendFailed -> getString(textFailedWords(component.model.value.kind))
                Notice.GreetingFailed -> getString(Res.string.chat_greeting_failed)
                Notice.SendAgainFailed -> getString(Res.string.outbox_send_again_failed)
                Notice.TooOldToSendAgain -> getString(Res.string.outbox_send_again_too_old)
                Notice.StillNobodyNear -> getString(Res.string.live_still_nobody)
                Notice.NoPrivateChat -> getString(Res.string.live_no_private_chat)
                is Notice.Forwarded -> if (notice.toSavedOnly) {
                    getString(Res.string.saved_forwarded_snackbar)
                } else {
                    getPluralString(Res.plurals.forward_done, notice.chats, notice.chats)
                }
                is Notice.ForwardFailed -> getString(
                    when {
                        notice.toSavedOnly && notice.some -> Res.string.saved_forward_partly
                        notice.toSavedOnly -> Res.string.saved_forward_failed
                        notice.some -> Res.string.forward_partly
                        else -> Res.string.forward_failed
                    },
                )
                Notice.Copied -> getString(Res.string.chat_copied)
                Notice.VoiceSendFailed -> getString(voiceFailedWords(component.model.value.kind))
                Notice.TooOldToEdit -> getString(Res.string.chat_edit_too_old)
                Notice.CameraUnavailable -> getString(Res.string.chat_camera_unavailable)
                is Notice.NoAppForFile -> getString(Res.string.file_no_app)
                Notice.FileUnreadable -> getString(Res.string.file_unreadable)
                Notice.FileSaved -> getString(Res.string.file_saved)
                Notice.FileNotSaved -> getString(Res.string.file_not_saved)
                Notice.MessageGone -> getString(Res.string.chat_message_gone)
                Notice.VoiceNotHereYet -> getString(Res.string.chat_voice_not_here)
                Notice.VoiceNotPlayable -> getString(Res.string.chat_voice_not_playable)
                is Notice.VoiceUnavailable -> getString(notice.reason.message)
                Notice.HoldToRecord -> getString(Res.string.chat_rec_hold_hint)
                is Notice.Blocked -> getString(Res.string.block_done, notice.name.nickname?.let { "\u2068$it\u2069" } ?: getString(Res.string.peer_name, notice.name.code))
            }
            showing = launch {
                if (notice is Notice.NoAppForFile) {
                    val answer = hostState.showSnackbar(message, actionLabel = getString(Res.string.chat_action_share), duration = SnackbarDuration.Long)
                    if (answer == SnackbarResult.ActionPerformed) component.onFileShareClicked(notice.key)
                } else if (notice is Notice.Blocked) {
                    val answer = hostState.showSnackbar(message, actionLabel = getString(Res.string.home_snackbar_undo), duration = SnackbarDuration.Long)
                    if (answer == SnackbarResult.ActionPerformed) component.onUndoBlockClicked(notice.peer)
                } else {
                    hostState.showSnackbar(message, duration = SnackbarDuration.Short)
                }
            }
        }
    }
}

/** Opens the system's screens for a file of the chat. */
@Composable
private fun FileRequestEffect(component: ChatComponent) {
    val open by rememberUpdatedState(rememberFileOpener())
    // The repository deletes the copy, whatever became of it.
    val share by rememberUpdatedState(rememberShare(onEnded = {}))
    val save by rememberUpdatedState(rememberFileSaver(component::onFilePlaceChosen))
    LaunchedEffect(component) {
        component.fileRequests.collect { request ->
            when (request) {
                is FileRequest.Open -> if (!open(request.path)) component.onFileNotOpened(request.key)
                // False only while another screen of the system is up.
                is FileRequest.Share -> share(request.path)
                is FileRequest.Save -> save(request.key, request.path, request.name)
            }
        }
    }
}

@Composable
private fun ChatSnackbar(data: SnackbarData) {
    Snackbar(data, modifier = Modifier.padding(AppTokens.Spacing.space200))
}

/** Plain holder: the screen's coordinates change on every layout, which must not recompose anything. */
private class CoordinatesHolder {
    var coordinates: LayoutCoordinates? = null
}

/**
 * The messages, newest at the bottom (reverse layout from the composer up). Rows the screen already showed
 * appear in place; a message that arrives or is sent while the chat is open rises in (a fade under reduce
 * motion). The list follows a new message only when it stood at the latest one; it goes to another place when the
 * component gives one ([Model.place]: the first unread message, your own new one, a quote's original). A drag on the list hides the keyboard, as in Telegram. While the peer types, the
 * typing bubble is the bottom row (index 0, so the messages start at [typingLead]); it shows in place when the list is
 * at the bottom and never moves the list while older messages are read.
 */
@Composable
private fun MessageList(
    model: Model,
    peerName: String,
    listState: LazyListState,
    barPadding: PaddingValues,
    motion: AppMotion,
    component: ChatComponent,
    authorMenu: Menu.Author?,
    linkMenu: Menu.Link?,
    onMessageTap: (MessageKey, LayoutCoordinates?, Offset?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reversed = remember(model.items) { model.items.asReversed() }
    val typing = typingLead(model) > 0
    val lead = typingLead(model)
    val density = LocalDensity.current
    val arrived = remember { ArrivedRows() }
    val following = remember { Following() }
    // Asked before the new rows are laid out: the list still stands where it did.
    val follows = remember(model.items) {
        arrived.follow(model.items, model.hasNewer) &&
            Snapshot.withoutReadObservation { following.on != null || listState.isAtEnd(lead, density) }
    }
    val risePx = with(LocalDensity.current) { RiseDistance.roundToPx() }
    val selecting = model.selection != null

    suspend fun scrollTo(index: Int) {
        if (motion.reduceMotion) listState.scrollToItem(index) else listState.animateScrollToItem(index)
    }

    // At the very bottom the bubble takes index 0 in view; the list would otherwise keep the newest message in place
    // and the bubble under it, out of sight. Anywhere else the list keeps its rows where they are.
    remember(typing) {
        if (typing) {
            Snapshot.withoutReadObservation {
                if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
                    listState.requestScrollToItem(0)
                }
            }
        }
        typing
    }

    // Telegram: dragging the messages puts the keyboard away (the draft stays in the field).
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                keyboard?.hide()
                focusManager.clearFocus()
            }
        }
    }

    LaunchedEffect(reversed.firstOrNull()?.id) {
        if (!follows || model.place != null) return@LaunchedEffect
        val me = Any()
        following.on = me
        try {
            scrollTo(0)
        } finally {
            if (following.on === me) following.on = null
        }
    }
    ListPlaceEffect(listState, model.place, reversed, lead, barPadding, motion.reduceMotion, component::onListPlaced)
    RowsShownEffect(listState, enabled = model.place == null, component::onRowsShown)
    ListStandsEffect(listState, enabled = model.place == null, lead, model.hasNewer, component::onListStands)

    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val listPadding = remember(barPadding, sides) { BarPadding(barPadding, top = 8.dp, bottom = 8.dp, sides = sides) }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        reverseLayout = true,
        contentPadding = listPadding,
    ) {
        if (typing) {
            item(key = TYPING_ITEM_KEY, contentType = ROW_TYPING) {
                TypingBubble(
                    Modifier
                        .animateItem(
                            fadeInSpec = motion.fastEffects(),
                            placementSpec = if (motion.reduceMotion) null else motion.defaultSpatial(),
                            fadeOutSpec = motion.fastEffects(),
                        )
                        .padding(top = 8.dp),
                )
            }
        }
        itemsIndexed(
            items = reversed,
            key = { _, item -> item.id },
            contentType = { _, item ->
                when (item) {
                    is Item.Day -> ROW_DAY
                    is Item.NewMessages -> ROW_NEW_MESSAGES
                    is Item.System -> ROW_SYSTEM
                    is Item.Message -> ROW_MESSAGE
                }
            },
        ) { index, item ->
            // The gap above a row: 2 dp inside a run of bubbles, 8 dp otherwise, none above the oldest.
            val top = when {
                index == reversed.lastIndex -> 0.dp
                item is Item.Message && item.joined -> 2.dp
                else -> 8.dp
            }
            // Only a row that arrives while the chat is open gets the rise animation; the rest (the history and
            // rows scrolling back into view) skip AnimatedVisibility, which is a Transition and a layout per row.
            val rises = remember { arrived.rises(item.id) }
            SideEffect { arrived.markShown(item.id) }
            val rowModifier = Modifier
                .animateItem(
                    fadeInSpec = null,
                    placementSpec = if (motion.reduceMotion) null else motion.defaultSpatial(),
                    fadeOutSpec = motion.fastEffects(),
                )
                .padding(top = top)
            val row: @Composable () -> Unit = {
                when (item) {
                    is Item.Day -> DaySeparator(item.day, Modifier.padding(horizontal = 16.dp))
                    is Item.NewMessages -> NewMessagesDivider(item.count, Modifier.padding(horizontal = 16.dp))
                    is Item.System -> SystemRow(item.event, item.time, peerName, Modifier.padding(horizontal = 16.dp), item.name)
                    is Item.Message -> MessageRow(
                        message = item,
                        peerName = peerName,
                        canReply = model.canReply && item.canReply,
                        selecting = selecting,
                        onClick = { coordinates, tap -> onMessageTap(item.key, coordinates, tap) },
                        onLongPress = { component.onMessageLongPressed(item.key) },
                        onReply = { component.onMessageSwiped(item.key) },
                        onQuoteClick = { component.onQuoteClicked(item.key) },
                        onReactionClick = { emoji: String -> component.onReactionClicked(item.key, emoji) }.takeIf { model.canReact },
                        onMoreReactionsClick = { component.onMoreReactionsClicked(item.key) },
                        onSendAgainClick = { component.onSendAgainClicked(item.key) },
                        onVoiceClick = { component.onVoiceClicked(item.key) },
                        onPhotoClick = component::onPhotoClicked,
                        onFileClick = { component.onFileClicked(item.key) },
                        onFileCancelClick = { component.onFileCancelClicked(item.key) },
                        searchQuery = model.search?.query,
                        canSelect = model.canSelect,
                        endsRun = (reversed.getOrNull(index - 1) as? Item.Message)?.joined != true,
                        onAuthorClick = { component.onAuthorClicked(item.key) },
                        authorMenu = authorMenu?.takeIf { it.message == item.key }?.let { menu ->
                            { key(menu) { AuthorMenu(menu.component) } }
                        },
                        onLinkLongPress = { component.onLinkLongPressed(item.key, it.text, it.url) },
                        linkMenu = linkMenu?.takeIf { it.message == item.key }?.let { menu ->
                            { key(menu) { LinkMenu(menu.component) } }
                        },
                    )
                }
            }
            if (rises) {
                val appear = remember { MutableTransitionState(false).apply { targetState = true } }
                AnimatedVisibility(
                    visibleState = appear,
                    enter = motion.riseEnter(risePx),
                    exit = ExitTransition.None,
                    modifier = rowModifier,
                ) { row() }
            } else {
                Box(rowModifier) { row() }
            }
        }
    }
}

/**
 * The room of the bars over the list ([bars], from the Scaffold) plus [top] and [bottom]; null leaves that bar out. It
 * asks [bars] only while the caller is measured, so the composer riding on the keyboard lays the list out again
 * without recomposing it.
 */
@Immutable
private data class BarPadding(
    private val bars: PaddingValues,
    private val top: Dp? = 0.dp,
    private val bottom: Dp? = 0.dp,
    private val sides: PaddingValues = PaddingValues(0.dp),
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = sides.calculateLeftPadding(layoutDirection)

    override fun calculateTopPadding(): Dp = if (top == null) 0.dp else bars.calculateTopPadding() + top

    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = sides.calculateRightPadding(layoutDirection)

    override fun calculateBottomPadding(): Dp = if (bottom == null) 0.dp else bars.calculateBottomPadding() + bottom
}

/** How far a new message rises. */
private val RiseDistance = 48.dp

/** The typing bubble's key: not a message id, so no message row can take its place. */
private const val TYPING_ITEM_KEY = "typing-bubble"

/** How many rows sit under the messages in the reversed list: the typing bubble while the peer types, at the end of the chat only. */
private fun typingLead(model: Model): Int = if (model.typing && !model.hasNewer) 1 else 0

/** Plain holder: the scroll to a new message that runs now. */
private class Following {
    var on: Any? = null
}

/**
 * Telegram's floating date: while the list moves, the day of the topmost visible message shows under the top
 * bar; it fades 1 s after the list stops. Not shown while that day's own separator is the topmost row.
 */
@Composable
private fun FloatingDay(listState: LazyListState, items: List<Item>, lead: Int, motion: AppMotion, modifier: Modifier = Modifier) {
    val reversed = remember(items) { items.asReversed() }
    val day by remember(reversed, lead) {
        derivedStateOf {
            val row = listState.layoutInfo.visibleItemsInfo.maxByOrNull { it.index }?.index ?: return@derivedStateOf null
            val top = (row - lead).coerceAtLeast(0)
            if (reversed.getOrNull(top) is Item.Day) return@derivedStateOf null
            var found: DayLabel? = null
            for (index in top..reversed.lastIndex) {
                val item = reversed[index]
                if (item is Item.Day) {
                    found = item.day
                    break
                }
            }
            found
        }
    }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collectLatest { scrolling ->
            if (scrolling) {
                visible = true
            } else {
                delay(FLOATING_DAY_HOLD_MILLIS)
                visible = false
            }
        }
    }
    // Keeps the last day while the pill fades out.
    var last by remember { mutableStateOf<DayLabel?>(null) }
    LaunchedEffect(day) { day?.let { last = it } }
    AnimatedVisibility(
        visible = visible && day != null,
        modifier = modifier,
        enter = motion.fadeEnter(),
        exit = motion.fadeExit(),
    ) {
        last?.let { FloatingDayPill(it) }
    }
}

private const val FLOATING_DAY_HOLD_MILLIS = 1_000L

/**
 * The scroll-down circle above the composer while the end of the chat is out of view, with the number of [unread] messages below.
 * Where it goes is the component's.
 */
@Composable
private fun ScrollDown(
    listState: LazyListState,
    hasNewer: Boolean,
    unread: Int,
    onClick: () -> Unit,
    lead: Int,
    motion: AppMotion,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val away by remember(listState, lead, density) { derivedStateOf { !listState.isAtEnd(lead, density) } }

    AnimatedVisibility(
        visible = hasNewer || away,
        modifier = modifier,
        enter = if (motion.reduceMotion) motion.fadeEnter() else scaleIn(motion.fastSpatial(), initialScale = 0.6f) + fadeIn(motion.fastEffects()),
        exit = if (motion.reduceMotion) motion.fadeExit() else scaleOut(motion.fastSpatial(), targetScale = 0.6f) + fadeOut(motion.fastEffects()),
    ) {
        Box {
            CircleIconButton(
                painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
                contentDescription = if (unread > 0) {
                    pluralStringResource(Res.plurals.chat_scroll_latest_new, unread, unread)
                } else {
                    stringResource(Res.string.chat_scroll_latest)
                },
                onClick = onClick,
            )
            if (unread > 0) {
                NewCountBadge(unread, Modifier.align(Alignment.TopCenter).offset(y = (-8).dp))
            }
        }
    }
}

/** The count over the scroll-down circle, drawn like the chat list's unread badge. The circle's label says it. */
@Composable
private fun NewCountBadge(count: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .heightIn(min = 20.dp)
            .widthIn(min = 20.dp)
            .clip(CircleShape)
            .background(colors.tertiary)
            .padding(horizontal = 6.dp)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onTertiary,
            maxLines = 1,
        )
    }
}

@Composable
private fun ChatPreview(
    state: PreviewChatComponent.State,
    overlay: PreviewChatComponent.Overlay? = null,
    dark: Boolean = false,
) {
    AppTheme(darkTheme = dark) {
        ChatContent(remember(state, overlay) { PreviewChatComponent(state, overlay) })
    }
}

/** The snackbar as the host draws it; a static preview does not run the host's effect. */
@Composable
private fun ReactionLimitPreview(dark: Boolean) {
    AppTheme(darkTheme = dark) {
        val message = pluralStringResource(Res.plurals.chat_reaction_limit, 8, 8)
        Box(Modifier.background(MaterialTheme.colorScheme.surface)) {
            ChatSnackbar(remember(message) { PreviewSnackbarData(message) })
        }
    }
}

private class PreviewSnackbarData(message: String) : SnackbarData {
    override val visuals: SnackbarVisuals = object : SnackbarVisuals {
        override val message: String = message
        override val actionLabel: String? = null
        override val withDismissAction: Boolean = false
        override val duration: SnackbarDuration = SnackbarDuration.Short
    }

    override fun performAction() = Unit

    override fun dismiss() = Unit
}

@Preview
@Composable
private fun ChatReactionLimitLightPreview() = ReactionLimitPreview(dark = false)

@Preview
@Composable
private fun ChatReactionLimitDarkPreview() = ReactionLimitPreview(dark = true)

@Preview
@Composable
private fun ChatLightPreview() = ChatPreview(PreviewChatComponent.State.Normal)

@Preview
@Composable
private fun ChatDarkPreview() = ChatPreview(PreviewChatComponent.State.Normal, dark = true)

@Preview
@Composable
private fun ChatEmptyLightPreview() = ChatPreview(PreviewChatComponent.State.Empty)

@Preview
@Composable
private fun ChatEmptyDarkPreview() = ChatPreview(PreviewChatComponent.State.Empty, dark = true)

@Preview(widthDp = 320, heightDp = 568)
@Composable
private fun ChatEmptySmallPreview() = ChatPreview(PreviewChatComponent.State.Empty)

@Preview(widthDp = 320, heightDp = 568, fontScale = 2f)
@Composable
private fun ChatEmptyLargeTextDarkPreview() = ChatPreview(PreviewChatComponent.State.Empty, dark = true)

@Preview
@Composable
private fun ChatSavedPreview() = ChatPreview(PreviewChatComponent.State.Saved)

@Preview
@Composable
private fun ChatSavedEmptyPreview() = ChatPreview(PreviewChatComponent.State.SavedEmpty)

@Preview
@Composable
private fun ChatLivePreview() = ChatPreview(PreviewChatComponent.State.Live)

@Preview
@Composable
private fun ChatLiveDarkPreview() = ChatPreview(PreviewChatComponent.State.Live, dark = true)

@Preview
@Composable
private fun ChatLiveNamesPreview() = ChatPreview(PreviewChatComponent.State.LiveNames)

@Preview
@Composable
private fun ChatLiveNamesDarkPreview() = ChatPreview(PreviewChatComponent.State.LiveNames, dark = true)

@Preview
@Composable
private fun ChatLiveEmptyPreview() = ChatPreview(PreviewChatComponent.State.LiveEmpty)

@Preview
@Composable
private fun ChatLiveNotSentPreview() = ChatPreview(PreviewChatComponent.State.LiveNotSent)

@Preview
@Composable
private fun ChatLiveLeftPreview() = ChatPreview(PreviewChatComponent.State.LiveLeft)

@Preview
@Composable
private fun ChatLiveAuthorMenuPreview() = ChatPreview(PreviewChatComponent.State.Live, PreviewChatComponent.Overlay.AuthorMenu)

@Preview
@Composable
private fun ChatNoPeersPreview() = ChatPreview(PreviewChatComponent.State.NoPeers)

@Preview
@Composable
private fun ChatOutOfRangePreview() = ChatPreview(PreviewChatComponent.State.OutOfRange)

@Preview
@Composable
private fun ChatErrorLightPreview() = ChatPreview(PreviewChatComponent.State.Error)

@Preview
@Composable
private fun ChatErrorDarkPreview() = ChatPreview(PreviewChatComponent.State.Error, dark = true)

@Preview
@Composable
private fun ChatTypingLongPreview() = ChatPreview(PreviewChatComponent.State.TypingLong)

@Preview
@Composable
private fun ChatLimitNearPreview() = ChatPreview(PreviewChatComponent.State.LimitNear)

@Preview
@Composable
private fun ChatLimitOverPreview() = ChatPreview(PreviewChatComponent.State.LimitOver)

@Preview
@Composable
private fun ChatSearchPreview() = ChatPreview(PreviewChatComponent.State.Search)

@Preview
@Composable
private fun ChatSearchDarkPreview() = ChatPreview(PreviewChatComponent.State.Search, dark = true)

@Preview
@Composable
private fun ChatReplyingPreview() = ChatPreview(PreviewChatComponent.State.Replying)

@Preview
@Composable
private fun ChatQuoteJumpPreview() = ChatPreview(PreviewChatComponent.State.QuoteJump)

@Preview
@Composable
private fun ChatReactionsPreview() = ChatPreview(PreviewChatComponent.State.Reactions)

@Preview
@Composable
private fun ChatReactionsManyDarkPreview() = ChatPreview(PreviewChatComponent.State.ReactionsMany, dark = true)

@Preview
@Composable
private fun ChatUnreadPreview() = ChatPreview(PreviewChatComponent.State.Unread)

@Preview
@Composable
private fun ChatSelectLightPreview() = ChatPreview(PreviewChatComponent.State.Select)

@Preview
@Composable
private fun ChatSelectDarkPreview() = ChatPreview(PreviewChatComponent.State.Select, dark = true)

@Preview
@Composable
private fun ChatBlockedPreview() = ChatPreview(PreviewChatComponent.State.Blocked)

@Preview
@Composable
private fun ChatMutedPreview() = ChatPreview(PreviewChatComponent.State.Muted)

@Preview
@Composable
private fun ChatVoicePreview() = ChatPreview(PreviewChatComponent.State.Voice)

@Preview
@Composable
private fun ChatAlbumsLightPreview() = ChatPreview(PreviewChatComponent.State.Albums)

@Preview
@Composable
private fun ChatAlbumsDarkPreview() = ChatPreview(PreviewChatComponent.State.Albums, dark = true)

@Preview
@Composable
private fun ChatAlbumTilesPreview() = ChatPreview(PreviewChatComponent.State.AlbumTiles)

@Preview
@Composable
private fun ChatQueuedMediaPreview() = ChatPreview(PreviewChatComponent.State.QueuedMedia)

@Preview
@Composable
private fun ChatMediaTransferPreview() = ChatPreview(PreviewChatComponent.State.MediaTransfer)

@Preview
@Composable
private fun ChatMediaPausedPreview() = ChatPreview(PreviewChatComponent.State.MediaPaused)

@Preview
@Composable
private fun ChatMessageMenuLightPreview() =
    ChatPreview(PreviewChatComponent.State.Normal, PreviewChatComponent.Overlay.MessageMenu)

@Preview
@Composable
private fun ChatMessageMenuDarkPreview() =
    ChatPreview(PreviewChatComponent.State.Normal, PreviewChatComponent.Overlay.MessageMenu, dark = true)

@Preview
@Composable
private fun ChatReactionMenuPreview() =
    ChatPreview(PreviewChatComponent.State.Normal, PreviewChatComponent.Overlay.ReactionMenu)

@Preview
@Composable
private fun ChatChatMenuPreview() = ChatPreview(PreviewChatComponent.State.Normal, PreviewChatComponent.Overlay.ChatMenu)

@Preview
@Composable
private fun ChatRecorderHoldPreview() =
    ChatPreview(PreviewChatComponent.State.Voice, PreviewChatComponent.Overlay.RecorderHold)

@Preview
@Composable
private fun ChatRecorderRecordingPreview() =
    ChatPreview(PreviewChatComponent.State.Voice, PreviewChatComponent.Overlay.RecorderRecording)

@Preview
@Composable
private fun ChatRecorderLockedPreview() =
    ChatPreview(PreviewChatComponent.State.Voice, PreviewChatComponent.Overlay.RecorderLocked)

@Preview
@Composable
private fun ChatRecorderReviewDarkPreview() =
    ChatPreview(PreviewChatComponent.State.Voice, PreviewChatComponent.Overlay.RecorderReview, dark = true)
