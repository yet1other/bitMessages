package com.yet1other.bit.ui.screens.groupchat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.groupchat.GroupComponent
import com.yet1other.bit.feature.groupchat.GroupComponent.Dialog
import com.yet1other.bit.feature.groupchat.GroupComponent.Menu
import com.yet1other.bit.feature.groupchat.GroupComponent.Message
import com.yet1other.bit.feature.groupchat.GroupComponent.Model
import com.yet1other.bit.feature.groupchat.GroupComponent.Page
import com.yet1other.bit.feature.groupchat.GroupComponent.Reach
import com.yet1other.bit.feature.groupchat.PreviewGroupComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.group_empty_created
import com.yet1other.bit.resources.group_empty_in_area
import com.yet1other.bit.resources.group_empty_title
import com.yet1other.bit.resources.group_scroll_latest
import com.yet1other.bit.resources.ic_group
import com.yet1other.bit.ui.common.ChatWallpaper
import com.yet1other.bit.ui.common.EmptyState
import com.yet1other.bit.ui.common.LocalChatBackground
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.screens.groupchat.component.GroupBanner
import com.yet1other.bit.ui.screens.groupchat.component.GroupComposer
import com.yet1other.bit.ui.screens.groupchat.component.GroupMessageItem
import com.yet1other.bit.ui.screens.groupchat.component.GroupTopBar
import com.yet1other.bit.ui.screens.groupchat.component.ScrollToLatestButton
import com.yet1other.bit.ui.screens.groupchat.dialog.leave.LeaveGroupDialog
import com.yet1other.bit.ui.screens.groupchat.menu.group.GroupMenu
import com.yet1other.bit.ui.screens.groupchat.menu.message.GroupMessageMenu
import com.yet1other.bit.ui.screens.groupchat.page.members.MembersContent
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * C4 local group chat (Group.dc.html, Group-states, Groupmgmt-states): the floating top bar with the title pill and
 * the group menu, the banner under it, the message list (runs, albums, system lines, group delivery notes), the
 * floating composer, and the member list over the chat. The message menu covers the screen with its scrim; the
 * Leave confirmation is a dialog.
 */
@Composable
fun GroupContent(component: GroupComponent, modifier: Modifier = Modifier) {
    val model by component.model.subscribeAsState()
    val menuSlot by component.menuSlot.subscribeAsState()
    val dialogSlot by component.dialogSlot.subscribeAsState()
    val pageSlot by component.pageSlot.subscribeAsState()
    val motion = rememberAppMotion()
    val menu = menuSlot.child?.instance
    val members = (pageSlot.child?.instance as? Page.Members)?.component
    val messageMenu = (menu as? Menu.MessageActions)?.component

    Box(modifier.fillMaxSize()) {
        GroupChat(
            model = model,
            component = component,
            groupMenu = (menu as? Menu.Options)?.component?.let { options -> { GroupMenu(options) } },
            // The member list and the message menu cover the chat; screen readers skip what is under them.
            covered = members != null || messageMenu != null,
        )
        // Shared-element motion from the title pill is not drawn; the page fades in over the chat.
        AnimatedContent(
            targetState = members,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = { motion.fadeEnter() togetherWith motion.fadeExit() },
            contentKey = { it != null },
        ) { page ->
            if (page != null) MembersContent(page, Modifier.fillMaxSize())
        }
        if (messageMenu != null) GroupMessageMenu(messageMenu, Modifier.fillMaxSize())
    }

    dialogSlot.child?.instance?.let { dialog ->
        when (dialog) {
            is Dialog.Leave -> LeaveGroupDialog(dialog.component)
        }
    }
}

@Composable
private fun GroupChat(
    model: Model,
    component: GroupComponent,
    groupMenu: (@Composable () -> Unit)?,
    covered: Boolean,
) {
    val motion = rememberAppMotion()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var topHeight by remember { mutableIntStateOf(0) }
    var bottomHeight by remember { mutableIntStateOf(0) }
    val topPadding = with(density) { topHeight.toDp() }
    val bottomPadding = with(density) { bottomHeight.toDp() }
    // Newest at the bottom: the list runs from the composer up.
    val reversed = remember(model.messages) { model.messages.asReversed() }
    val awayFromLatest by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }

    suspend fun scrollToLatest() {
        if (motion.reduceMotion) listState.scrollToItem(0) else listState.animateScrollToItem(0)
    }

    // A new message at the bottom: follow it when the list was at the latest one, or when it is yours.
    val newest = reversed.firstOrNull()
    LaunchedEffect(newest?.key) {
        if (newest == null) return@LaunchedEffect
        val mine = when (newest) {
            is Message.Text -> newest.sender == null
            is Message.Album -> newest.sender == null
            is Message.Event -> false
        }
        if (listState.firstVisibleItemIndex <= 1 || mine) scrollToLatest()
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .then(if (covered) Modifier.clearAndSetSemantics { } else Modifier),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Box(Modifier.fillMaxSize()) {
            ChatWallpaper(LocalChatBackground.current, Modifier.matchParentSize())
            if (model.messages.isEmpty()) {
                EmptyState(
                    title = stringResource(Res.string.group_empty_title),
                    icon = painterResource(Res.drawable.ic_group),
                    body = emptyBody(model),
                    iconShape = null,
                    modifier = Modifier.fillMaxSize().padding(top = topPadding, bottom = bottomPadding),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    reverseLayout = true,
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        // Under a banner the list starts 16 dp below it.
                        top = topPadding + if (model.banner != null) 16.dp else 0.dp,
                        bottom = bottomPadding + 8.dp,
                    ),
                ) {
                    items(reversed, key = { it.key.value }) { message ->
                        GroupMessageItem(
                            message = message,
                            component = component,
                            modifier = Modifier.animateItem(
                                fadeInSpec = motion.defaultEffects(),
                                placementSpec = if (motion.reduceMotion) null else motion.defaultSpatial(),
                                fadeOutSpec = motion.fastEffects(),
                            ),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .onSizeChanged { topHeight = it.height },
            ) {
                GroupTopBar(
                    model = model,
                    onBackClicked = component::onBackClicked,
                    onHeaderClicked = component::onHeaderClicked,
                    onMenuClicked = component::onMenuClicked,
                    menu = { groupMenu?.invoke() },
                )
                model.banner?.let { banner ->
                    GroupBanner(
                        banner = banner,
                        muted = model.muted,
                        onArchiveClicked = component::onArchiveClicked,
                        onMuteClicked = component::onMuteClicked,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }

            ScrollToLatestButton(
                visible = awayFromLatest && model.messages.isNotEmpty(),
                label = stringResource(Res.string.group_scroll_latest),
                onClick = { scope.launch { scrollToLatest() } },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 4.dp, bottom = bottomPadding),
            )

            GroupComposer(
                groupName = model.name,
                composer = model.composer,
                onTextChanged = component::onTextChanged,
                onSendClicked = component::onSendClicked,
                onAttachClicked = component::onAttachClicked,
                onReplyCancelled = component::onReplyCancelled,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { bottomHeight = it.height },
            )
        }
    }
}

/** "You created Camp B. 3 members are in this area." Each sentence only when it is true. */
@Composable
private fun emptyBody(model: Model): String? {
    val created = if (model.createdByYou) stringResource(Res.string.group_empty_created, model.name) else null
    val inArea = model.reach as? Reach.InArea
    val nearby = if (inArea != null && inArea.count > 0) {
        pluralStringResource(Res.plurals.group_empty_in_area, inArea.count, inArea.count)
    } else {
        null
    }
    return listOfNotNull(created, nearby).joinToString(" ").ifEmpty { null }
}

@Composable
private fun GroupPreview(state: PreviewGroupComponent.State, dark: Boolean) {
    AppTheme(darkTheme = dark) {
        GroupContent(remember(state) { PreviewGroupComponent(state) })
    }
}

@Preview
@Composable
private fun GroupLightPreview() = GroupPreview(PreviewGroupComponent.State.Normal, dark = false)

@Preview
@Composable
private fun GroupDarkPreview() = GroupPreview(PreviewGroupComponent.State.Normal, dark = true)

@Preview
@Composable
private fun GroupAlbumPreview() = GroupPreview(PreviewGroupComponent.State.Album, dark = false)

@Preview
@Composable
private fun GroupAlbumDarkPreview() = GroupPreview(PreviewGroupComponent.State.Album, dark = true)

@Preview
@Composable
private fun GroupHistoryPreview() = GroupPreview(PreviewGroupComponent.State.History, dark = false)

@Preview
@Composable
private fun GroupMostAwayPreview() = GroupPreview(PreviewGroupComponent.State.MostAway, dark = false)

@Preview
@Composable
private fun GroupOutOfRangePreview() = GroupPreview(PreviewGroupComponent.State.OutOfRange, dark = false)

@Preview
@Composable
private fun GroupOutOfRangeDarkPreview() = GroupPreview(PreviewGroupComponent.State.OutOfRange, dark = true)

@Preview
@Composable
private fun GroupEmptyPreview() = GroupPreview(PreviewGroupComponent.State.Empty, dark = false)

@Preview
@Composable
private fun GroupMessageMenuPreview() = GroupPreview(PreviewGroupComponent.State.MessageMenu, dark = false)

@Preview
@Composable
private fun GroupMessageMenuDarkPreview() = GroupPreview(PreviewGroupComponent.State.MessageMenu, dark = true)

@Preview
@Composable
private fun GroupMenuPreview() = GroupPreview(PreviewGroupComponent.State.Menu, dark = false)

@Preview
@Composable
private fun GroupMutedMenuDarkPreview() = GroupPreview(PreviewGroupComponent.State.MutedMenu, dark = true)

@Preview
@Composable
private fun GroupMembersPreview() = GroupPreview(PreviewGroupComponent.State.Members, dark = false)

@Preview
@Composable
private fun GroupMembersDarkPreview() = GroupPreview(PreviewGroupComponent.State.Members, dark = true)

@Preview
@Composable
private fun GroupMemberSheetPreview() = GroupPreview(PreviewGroupComponent.State.MemberSheet, dark = false)

@Preview
@Composable
private fun GroupRemoveMemberPreview() = GroupPreview(PreviewGroupComponent.State.RemoveMember, dark = false)

@Preview
@Composable
private fun GroupLeavePreview() = GroupPreview(PreviewGroupComponent.State.Leave, dark = false)
