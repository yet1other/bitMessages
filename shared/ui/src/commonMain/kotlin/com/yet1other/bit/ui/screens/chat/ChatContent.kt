package com.yet1other.bit.ui.screens.chat

import com.yet1other.bit.resources.saved_empty_body
import com.yet1other.bit.resources.saved_title
import com.yet1other.bit.resources.ic_bookmark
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.feature.chat.ChatComponent
import com.yet1other.bit.feature.chat.ChatComponent.Dialog
import com.yet1other.bit.feature.chat.ChatComponent.Item
import com.yet1other.bit.feature.chat.ChatComponent.Menu
import com.yet1other.bit.feature.chat.ChatComponent.Model
import com.yet1other.bit.feature.chat.ChatComponent.Notice
import com.yet1other.bit.feature.chat.ChatComponent.Reach
import com.yet1other.bit.feature.chat.ChatComponent.Search
import com.yet1other.bit.feature.chat.ChatComponent.Selection
import com.yet1other.bit.feature.chat.ChatComponent.SelectionAction
import com.yet1other.bit.feature.chat.ChatComponent.Sheet
import com.yet1other.bit.feature.chat.DayLabel
import com.yet1other.bit.feature.chat.PreviewChatComponent
import com.yet1other.bit.resources.*
import com.yet1other.bit.ui.common.AppMotion
import com.yet1other.bit.ui.common.ChatWallpaper
import com.yet1other.bit.ui.common.CircleIconButton
import com.yet1other.bit.ui.common.EmptyState
import com.yet1other.bit.ui.common.FloatingBarDefaults
import com.yet1other.bit.ui.common.LocalChatBackground
import com.yet1other.bit.ui.common.frostedBar
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.screens.chat.component.BlockedComposer
import com.yet1other.bit.ui.screens.chat.component.ChatComposer
import com.yet1other.bit.ui.screens.chat.component.ChatSearchBar
import com.yet1other.bit.ui.screens.chat.component.ChatTopBar
import com.yet1other.bit.ui.screens.chat.component.DaySeparator
import com.yet1other.bit.ui.screens.chat.component.FloatingDayPill
import com.yet1other.bit.ui.screens.chat.component.MessageRow
import com.yet1other.bit.ui.screens.chat.component.NewMessagesDivider
import com.yet1other.bit.ui.screens.chat.component.NoPeersBanner
import com.yet1other.bit.ui.screens.chat.component.SelectionBar
import com.yet1other.bit.ui.screens.chat.component.SystemRow
import com.yet1other.bit.ui.screens.chat.component.peerNameText
import com.yet1other.bit.ui.screens.chat.dialog.delete.DeleteMessagesDialog
import com.yet1other.bit.ui.screens.chat.menu.chat.ChatMenu
import com.yet1other.bit.ui.screens.chat.menu.message.MessageMenu
import com.yet1other.bit.ui.screens.chat.sheet.attach.AttachSheet
import com.yet1other.bit.ui.screens.chat.sheet.emoji.EmojiPickerSheet
import com.yet1other.bit.ui.screens.chat.sheet.forward.ForwardSheet
import com.yet1other.bit.ui.screens.chat.sheet.info.MessageInfoSheet
import com.yet1other.bit.ui.screens.chat.sheet.reactions.ReactionsSheet
import com.yet1other.bit.ui.screens.chat.voice.VoiceRecorder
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

    val motion = rememberAppMotion()
    val listState = rememberLazyListState()
    val holdState = rememberVoiceHoldState()
    val haptics = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val peerName = peerNameText(model.peer.name)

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

    Box(modifier.fillMaxSize().onGloballyPositioned { root.coordinates = it }) {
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
                                saved = model.saved,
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
                    when {
                        model.composer.blocked -> BlockedComposer(peerName, component::onUnblockClicked)
                        recorder != null -> key(recorder) { VoiceRecorder(recorder, holdState = holdState) }
                        else -> ChatComposer(
                            composer = model.composer,
                            peerName = peerName,
                            onTextChange = component::onTextChanged,
                            onSendClick = component::onSendClicked,
                            onAttachClick = component::onAttachClicked,
                            onMicPress = component::onMicPressed,
                            onReplyCancel = component::onReplyCancelled,
                            micModifier = Modifier.voiceHoldStart(holdState, component::onMicPressed),
                        )
                    }
                }
            },
        ) { padding ->
            val background = LocalChatBackground.current
            if (model.items.isEmpty()) {
                Box(Modifier.fillMaxSize()) {
                    ChatWallpaper(background, Modifier.matchParentSize())
                    ChatEmpty(
                        peerName = peerName,
                        nearby = model.reach == Reach.Nearby,
                        saved = model.saved,
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
                    )
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    // The bars frost the background with the messages.
                    Box(Modifier.matchParentSize().hazeSource(hazeState)) {
                        ChatWallpaper(background, Modifier.matchParentSize())
                        MessageList(
                            model = model,
                            peerName = peerName,
                            listState = listState,
                            barPadding = padding,
                            motion = motion,
                            component = component,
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
                    FloatingDay(
                        listState = listState,
                        items = model.items,
                        motion = motion,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = padding.calculateTopPadding() + 8.dp),
                    )
                    ScrollToBottom(
                        listState = listState,
                        items = model.items,
                        motion = motion,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = padding.calculateBottomPadding())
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

    // Sheets and the dialog open their own windows; a new child gets a fresh sheet state.
    when (val sheet = sheetSlot.child?.instance) {
        is Sheet.Info -> key(sheet) { MessageInfoSheet(sheet.component) }
        is Sheet.EmojiPicker -> key(sheet) { EmojiPickerSheet(sheet.component) }
        is Sheet.Reactions -> key(sheet) { ReactionsSheet(sheet.component) }
        is Sheet.Attach -> key(sheet) { AttachSheet(sheet.component) }
        is Sheet.Forward -> key(sheet) { ForwardSheet(sheet.component) }
        null -> Unit
    }
    when (val dialog = dialogSlot.child?.instance) {
        is Dialog.DeleteMessages -> key(dialog) { DeleteMessagesDialog(dialog.component) }
        null -> Unit
    }
}

/**
 * Shows each of the component's notices once, as a short snackbar. A notice that comes while one is showing is
 * dropped, so repeated taps do not queue up several; only a failed Forward takes its place. The Material host announces it politely to screen readers and
 * keeps it longer while one is on.
 */
@Composable
private fun NoticeEffect(component: ChatComponent, hostState: SnackbarHostState) {
    LaunchedEffect(component, hostState) {
        var showing: Job? = null
        component.notices.collect { notice ->
            if (showing?.isActive == true) {
                if (notice !is Notice.ForwardFailed) return@collect
                showing?.cancel()
            }
            val message = when (notice) {
                is Notice.ReactionLimit -> getPluralString(Res.plurals.chat_reaction_limit, notice.max, notice.max)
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
            }
            showing = launch { hostState.showSnackbar(message, duration = SnackbarDuration.Short) }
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

/** "No messages yet" with the lock: messages are end-to-end encrypted, and "Sam is nearby now." while nearby. */
@Composable
private fun ChatEmpty(peerName: String, nearby: Boolean, saved: Boolean, modifier: Modifier = Modifier) {
    val encrypted = stringResource(Res.string.chat_empty_body, peerName)
    val body = when {
        // Saved messages (C16): what it is for, and that nothing here is sent.
        saved -> stringResource(Res.string.saved_empty_body)
        nearby -> encrypted + " " + stringResource(Res.string.chat_empty_nearby, peerName)
        else -> encrypted
    }
    // Scrolls when large text makes it taller than the space between the bars; centred otherwise.
    Column(modifier, verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyState(
            title = stringResource(if (saved) Res.string.saved_title else Res.string.chat_empty),
            icon = painterResource(if (saved) Res.drawable.ic_bookmark else Res.drawable.ic_lock),
            body = body,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * The messages, newest at the bottom (reverse layout from the composer up). Rows the screen already showed
 * appear in place; a message that arrives or is sent while the chat is open rises in (a fade under reduce
 * motion). The list follows a new message when it was at the latest one or the message is yours, and scrolls
 * to the original of a tapped quote. A drag on the list hides the keyboard, as in Telegram.
 */
@Composable
private fun MessageList(
    model: Model,
    peerName: String,
    listState: LazyListState,
    barPadding: PaddingValues,
    motion: AppMotion,
    component: ChatComponent,
    onMessageTap: (MessageKey, LayoutCoordinates?, Offset?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reversed = remember(model.items) { model.items.asReversed() }
    val seen = remember { SeenItems() }
    seen.baseline(model.items)
    val risePx = with(LocalDensity.current) { RiseDistance.roundToPx() }
    val selecting = model.selection != null

    suspend fun scrollTo(index: Int) {
        if (motion.reduceMotion) listState.scrollToItem(index) else listState.animateScrollToItem(index)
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

    val newest = reversed.firstOrNull()
    LaunchedEffect(newest?.id) {
        if (newest == null) return@LaunchedEffect
        val mine = newest is Item.Message && newest.mine
        if (listState.firstVisibleItemIndex <= 1 || mine) scrollTo(0)
    }

    val highlighted = remember(model.items) {
        model.items.firstOrNull { it is Item.Message && it.highlighted }?.id
    }
    LaunchedEffect(highlighted) {
        val id = highlighted ?: return@LaunchedEffect
        val index = reversed.indexOfFirst { it.id == id }
        if (index >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == index }) scrollTo(index)
    }

    val layoutDirection = LocalLayoutDirection.current
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        reverseLayout = true,
        contentPadding = PaddingValues(
            start = sides.calculateStartPadding(layoutDirection),
            end = sides.calculateEndPadding(layoutDirection),
            top = barPadding.calculateTopPadding() + 8.dp,
            bottom = barPadding.calculateBottomPadding() + 8.dp,
        ),
    ) {
        itemsIndexed(
            items = reversed,
            key = { _, item -> item.id },
            contentType = { _, item ->
                when (item) {
                    is Item.Day -> 0
                    is Item.NewMessages -> 1
                    is Item.System -> 2
                    is Item.Message -> 3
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
            val rises = remember { seen.isNew(item.id) }
            SideEffect { seen.markShown(item.id) }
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
                    is Item.System -> SystemRow(item.event, item.time, peerName, Modifier.padding(horizontal = 16.dp))
                    is Item.Message -> MessageRow(
                        message = item,
                        peerName = peerName,
                        canReply = model.canReply,
                        selecting = selecting,
                        onClick = { coordinates, tap -> onMessageTap(item.key, coordinates, tap) },
                        onLongPress = { component.onMessageLongPressed(item.key) },
                        onReply = { component.onMessageSwiped(item.key) },
                        onQuoteClick = { component.onQuoteClicked(item.key) },
                        onReactionClick = { emoji -> component.onReactionClicked(item.key, emoji) },
                        onMoreReactionsClick = { component.onMoreReactionsClicked(item.key) },
                        onSendAgainClick = { component.onSendAgainClicked(item.key) },
                        searchQuery = model.search?.query,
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

/** How far a new message rises. */
private val RiseDistance = 48.dp

/**
 * Which rows the screen has shown. The first non-empty list (the history as the chat opens) is the baseline
 * and appears without motion; later rows rise in once, not again when they scroll back into view.
 */
private class SeenItems {
    private var ids: HashSet<String>? = null

    fun baseline(items: List<Item>) {
        if (ids == null && items.isNotEmpty()) ids = items.mapTo(HashSet()) { it.id }
    }

    fun isNew(id: String): Boolean = ids?.contains(id) == false

    fun markShown(id: String) {
        ids?.add(id)
    }
}

/**
 * Telegram's floating date: while the list moves, the day of the topmost visible message shows under the top
 * bar; it fades 1 s after the list stops. Not shown while that day's own separator is the topmost row.
 */
@Composable
private fun FloatingDay(listState: LazyListState, items: List<Item>, motion: AppMotion, modifier: Modifier = Modifier) {
    val reversed = remember(items) { items.asReversed() }
    val day by remember(reversed) {
        derivedStateOf {
            val top = listState.layoutInfo.visibleItemsInfo.maxByOrNull { it.index }?.index ?: return@derivedStateOf null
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
 * The scroll-down circle above the composer once the latest message is out of view. Telegram: incoming messages
 * that arrive while the list is scrolled up are counted on a badge until they come into view; reaching the
 * bottom clears the count.
 */
@Composable
private fun ScrollToBottom(listState: LazyListState, items: List<Item>, motion: AppMotion, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val away by remember { derivedStateOf { listState.firstVisibleItemIndex > 1 } }
    val reversed = remember(items) { items.asReversed() }

    // Ids of incoming messages that arrived while away. The first list the screen gets is the baseline.
    var known by remember { mutableStateOf<Set<String>?>(null) }
    val arrived = remember { mutableStateListOf<String>() }
    LaunchedEffect(items) {
        val ids = items.mapTo(HashSet()) { it.id }
        val before = known
        known = ids
        if (before == null) return@LaunchedEffect
        arrived.retainAll(ids)
        if (listState.firstVisibleItemIndex > 1) {
            items.forEach { if (it is Item.Message && !it.mine && it.id !in before) arrived += it.id }
        }
    }
    LaunchedEffect(away) {
        if (!away) arrived.clear()
    }
    // Still below the view: their index in the reversed list is under the first visible one.
    val unseen by remember(reversed) {
        derivedStateOf {
            val first = listState.firstVisibleItemIndex
            arrived.count { id -> reversed.indexOfFirst { it.id == id } in 0 until first }
        }
    }

    AnimatedVisibility(
        visible = away,
        modifier = modifier,
        enter = if (motion.reduceMotion) motion.fadeEnter() else scaleIn(motion.fastSpatial(), initialScale = 0.6f) + fadeIn(motion.fastEffects()),
        exit = if (motion.reduceMotion) motion.fadeExit() else scaleOut(motion.fastSpatial(), targetScale = 0.6f) + fadeOut(motion.fastEffects()),
    ) {
        Box {
            CircleIconButton(
                painter = painterResource(Res.drawable.ic_keyboard_arrow_down),
                contentDescription = if (unseen > 0) {
                    pluralStringResource(Res.plurals.chat_scroll_latest_new, unseen, unseen)
                } else {
                    stringResource(Res.string.chat_scroll_latest)
                },
                onClick = {
                    scope.launch {
                        if (motion.reduceMotion) listState.scrollToItem(0) else listState.animateScrollToItem(0)
                    }
                },
            )
            if (unseen > 0) {
                NewCountBadge(unseen, Modifier.align(Alignment.TopCenter).offset(y = (-8).dp))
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
private fun ChatRecorderSlideCancelPreview() =
    ChatPreview(PreviewChatComponent.State.Voice, PreviewChatComponent.Overlay.RecorderSlideCancel)

@Preview
@Composable
private fun ChatRecorderLockedPreview() =
    ChatPreview(PreviewChatComponent.State.Voice, PreviewChatComponent.Overlay.RecorderLocked)

@Preview
@Composable
private fun ChatRecorderReviewDarkPreview() =
    ChatPreview(PreviewChatComponent.State.Voice, PreviewChatComponent.Overlay.RecorderReview, dark = true)
