package com.yet1other.bit.ui.screens.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.profile.PreviewProfileComponent
import com.yet1other.bit.feature.profile.ProfileComponent
import com.yet1other.bit.feature.profile.ProfileComponent.ActionButton
import com.yet1other.bit.feature.profile.ProfileComponent.BlockRow
import com.yet1other.bit.feature.profile.ProfileComponent.Dialog
import com.yet1other.bit.feature.profile.ProfileComponent.FastTransfer
import com.yet1other.bit.feature.profile.ProfileComponent.Menu
import com.yet1other.bit.feature.profile.ProfileComponent.Page
import com.yet1other.bit.feature.profile.ProfileComponent.ProfileAction
import com.yet1other.bit.feature.profile.ProfileComponent.Reach
import com.yet1other.bit.feature.profile.ProfileComponent.Trust
import com.yet1other.bit.feature.profile.page.verify.PreviewVerifyComponent
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import com.yet1other.bit.resources.*
import com.yet1other.bit.ui.common.AppPageSlot
import com.yet1other.bit.ui.common.AvatarSize
import com.yet1other.bit.ui.common.CircleIconButton
import com.yet1other.bit.ui.common.FloatingBarDefaults
import com.yet1other.bit.ui.common.FloatingTitlePill
import com.yet1other.bit.ui.common.FloatingTitlePillDefaults
import com.yet1other.bit.ui.common.FloatingTopBar
import com.yet1other.bit.ui.common.NotSavedSnackbar
import com.yet1other.bit.ui.common.PeerAvatar
import com.yet1other.bit.ui.common.PeerNameLine
import com.yet1other.bit.ui.common.isLargeText
import com.yet1other.bit.ui.common.peerNameSpoken
import com.yet1other.bit.ui.common.peerNameText
import com.yet1other.bit.ui.common.rememberAppMotion
import com.yet1other.bit.ui.screens.block.BlockPeerDialog
import com.yet1other.bit.ui.screens.profile.dialog.UnverifyDialog
import com.yet1other.bit.ui.screens.profile.menu.more.ProfileMenu
import com.yet1other.bit.ui.screens.profile.page.verify.VerifyContent
import com.yet1other.bit.ui.screens.verify.mono
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * C7 peer profile (Profile.dc.html, Profile-states): the hero (96 dp avatar, name with the verified badge, status
 * line, reach), Message / Favorite / Verify, the fingerprint, the trust level, the fast transfer row and Block or
 * Unblock. Back and More float on top; once the hero scrolls away the title pill fades in (a tap scrolls back up).
 * The menu, the block dialog and the verification page ([AppPageSlot], over the profile) come from the
 * component's slots.
 *
 * Motion-profile's shared-element morph of the chat's title pill into the hero is not drawn: the pill fades.
 */
@Composable
fun ProfileContent(component: ProfileComponent, modifier: Modifier = Modifier) {
    val model by component.model.subscribeAsState()
    val menuSlot by component.menuSlot.subscribeAsState()
    val dialogSlot by component.dialogSlot.subscribeAsState()
    val motion = rememberAppMotion()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val peer = model.peer
    val name = peerNameText(peer.name)
    val nameLabel = peerNameSpoken(peer.name, peer.verified)

    AppPageSlot(
        slot = component.pageSlot,
        backHandler = component.backHandler,
        onBack = { page ->
            when (page) {
                is Page.Verify -> page.component.onCloseClicked()
            }
        },
        page = { page ->
            when (page) {
                is Page.Verify -> VerifyContent(page.component)
            }
        },
        modifier = modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            val top = FloatingBarDefaults.topWindowInsets.asPaddingValues().calculateTopPadding()
            val bottom = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding()
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                contentPadding = PaddingValues(top = top + ContentTop, bottom = bottom + 16.dp),
            ) {
                item(key = "hero") { Hero(model.peer, model.reach, nameLabel) }
                if (model.actions.isNotEmpty()) {
                    item(key = "actions") { Actions(model.actions, onClick = component::onActionClicked) }
                }
                item(key = "divider") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
                model.fingerprint?.let { fingerprint -> item(key = "fingerprint") { FingerprintSection(fingerprint) } }
                model.trust?.let { trust -> item(key = "trust") { TrustRow(trust) } }
                model.fastTransfer?.let { fast ->
                    item(key = "fast") { FastTransferRow(fast, name, onClick = component::onFastTransferClicked) }
                }
                model.block?.let { block -> item(key = "block") { BlockPeerRow(block, name, onClick = component::onBlockClicked) } }
            }
            FloatingTopBar(
                navigationIcon = {
                    CircleIconButton(
                        painter = painterResource(Res.drawable.ic_arrow_back),
                        contentDescription = stringResource(Res.string.common_back),
                        onClick = component::onBackClicked,
                    )
                },
                title = {
                    AnimatedVisibility(visible = scrolled, enter = motion.fadeEnter(), exit = motion.fadeExit()) {
                        TitlePill(
                            peer = model.peer,
                            reach = model.reach,
                            name = name,
                            nameLabel = nameLabel,
                            onClick = {
                                scope.launch {
                                    if (motion.reduceMotion) listState.scrollToItem(0) else listState.animateScrollToItem(0)
                                }
                            },
                        )
                    }
                },
                actions = {
                    if (model.hasMenu) {
                        Box {
                            CircleIconButton(
                                painter = painterResource(Res.drawable.ic_more_vert),
                                contentDescription = stringResource(Res.string.common_more_options),
                                onClick = component::onMoreClicked,
                            )
                            when (val menu = menuSlot.child?.instance) {
                                is Menu.More -> ProfileMenu(menu.component)
                                null -> Unit
                            }
                        }
                    }
                },
            )
            NotSavedSnackbar(component.notSaved, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
        }
    }
    when (val dialog = dialogSlot.child?.instance) {
        is Dialog.Block -> BlockPeerDialog(dialog.component)
        is Dialog.Unverify -> UnverifyDialog(dialog.component)
        null -> Unit
    }
}

/** The bar is 56 dp (48 dp slots and 4 dp padding); the hero starts 8 dp under it. */
private val ContentTop = 64.dp

/**
 * Avatar (38 % when blocked), "Sam K. #7C41" with the verified badge (a heading), the status line and the reach line. The
 * nickname wraps here and is never cut.
 */
@Composable
private fun Hero(peer: ProfileComponent.Peer, reach: Reach, nameLabel: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PeerAvatar(
            avatar = peer.avatar,
            initial = peer.initial,
            colorIndex = peer.colorIndex,
            size = AvatarSize.Hero,
            modifier = Modifier.alpha(if (peer.blocked) AppTokens.Opacity.disabledContent else 1f),
        )
        Row(
            modifier = Modifier.clearAndSetSemantics {
                contentDescription = nameLabel
                heading()
            },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PeerNameLine(
                name = peer.name,
                style = MaterialTheme.typography.headlineSmall.copy(textAlign = TextAlign.Center),
                modifier = Modifier.weight(1f, fill = false),
                maxLines = Int.MAX_VALUE,
            )
            if (peer.verified) {
                Icon(
                    painter = painterResource(Res.drawable.ic_verified),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(AppTokens.Size.icon),
                )
            }
        }
        peer.status?.let { status ->
            Text(
                text = status,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        val spoken = reachSpoken(reach)
        Row(
            modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(reachIcon(reach)),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(AppTokens.Size.iconMedium),
            )
            Text(
                text = reachShown(reach),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/**
 * The title pill once the hero is gone: 32 dp avatar, name with the verified badge, reach · lock. One node: "Sam K.,
 * verified. Nearby. End-to-end encrypted".
 */
@Composable
private fun TitlePill(peer: ProfileComponent.Peer, reach: Reach, name: String, nameLabel: String, onClick: () -> Unit) {
    val verifiedIcon: (@Composable RowScope.() -> Unit)? = if (peer.verified) {
        { FloatingTitlePillDefaults.TitleIcon(painterResource(Res.drawable.ic_verified)) }
    } else {
        null
    }
    val reachIconPainter = painterResource(reachIcon(reach))
    FloatingTitlePill(
        title = name,
        titleContent = { style -> PeerNameLine(peer.name, style, Modifier.weight(1f, fill = false)) },
        onClick = onClick,
        onClickLabel = stringResource(Res.string.profile_scroll_top),
        contentDescription = stringResource(
            Res.string.profile_pill_label,
            nameLabel,
            reachSpoken(reach),
            stringResource(Res.string.chat_encrypted),
        ),
        avatar = {
            PeerAvatar(
                avatar = peer.avatar,
                initial = peer.initial,
                colorIndex = peer.colorIndex,
                size = AvatarSize.Small,
                modifier = Modifier.alpha(if (peer.blocked) AppTokens.Opacity.disabledContent else 1f),
            )
        },
        titleIcons = verifiedIcon,
        status = {
            FloatingTitlePillDefaults.StatusIcon(reachIconPainter)
            FloatingTitlePillDefaults.StatusText(reachShown(reach))
            FloatingTitlePillDefaults.Separator()
            FloatingTitlePillDefaults.StatusIcon(painterResource(Res.drawable.ic_lock))
        },
        compactStatus = { FloatingTitlePillDefaults.StatusIcon(reachIconPainter) },
    )
}

/**
 * Message (filled), Favorite (tonal toggle, filled star when on), Verify (tonal), small buttons centred with 8 dp
 * gaps. They wrap when the width runs out and stack full width at large text. Disabled ones per the Model.
 */
@Composable
private fun Actions(actions: List<ActionButton>, onClick: (ProfileAction) -> Unit) {
    val stacked = isLargeText
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        actions.forEach { button ->
            ActionButtonView(button, onClick, if (stacked) Modifier.fillMaxWidth() else Modifier)
        }
    }
}

@Composable
private fun ActionButtonView(button: ActionButton, onClick: (ProfileAction) -> Unit, modifier: Modifier) {
    val reduce = rememberAppMotion().reduceMotion
    val height = ButtonDefaults.MinHeight
    val padding = ButtonDefaults.contentPaddingFor(height, hasStartIcon = true)
    val shapes = ButtonDefaults.shapes().let { if (reduce) ButtonShapes(it.shape, it.shape) else it }
    when (button.action) {
        ProfileAction.Message -> Button(
            onClick = { onClick(ProfileAction.Message) },
            shapes = shapes,
            modifier = modifier,
            enabled = button.enabled,
            contentPadding = padding,
        ) { ButtonContent(Res.drawable.ic_chat, stringResource(Res.string.profile_action_message)) }
        ProfileAction.Favorite -> FilledTonalToggleButton(
            checked = button.on,
            onCheckedChange = { onClick(ProfileAction.Favorite) },
            modifier = modifier,
            enabled = button.enabled,
            shapes = ToggleButtonDefaults.shapesFor(height).let {
                if (reduce) ToggleButtonShapes(it.shape, it.shape, it.checkedShape) else it
            },
            contentPadding = padding,
        ) {
            ButtonContent(
                icon = if (button.on) Res.drawable.ic_star_filled else Res.drawable.ic_star,
                label = stringResource(Res.string.profile_action_favorite),
            )
        }
        ProfileAction.Verify -> FilledTonalButton(
            onClick = { onClick(ProfileAction.Verify) },
            shapes = shapes,
            modifier = modifier,
            enabled = button.enabled,
            contentPadding = padding,
        ) { ButtonContent(Res.drawable.ic_verified, stringResource(Res.string.profile_action_verify)) }
    }
}

@Composable
private fun ButtonContent(icon: DrawableResource, label: String) {
    val height = ButtonDefaults.MinHeight
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)))
    Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
    Text(label, textAlign = TextAlign.Center)
}

/** "Fingerprint" and the 8 groups in mono (two lines of four), read by group: "Fingerprint: 7C41, E0B2, …". */
@Composable
private fun FingerprintSection(fingerprint: List<String>) {
    val label = stringResource(Res.string.profile_fingerprint_a11y, fingerprint.joinToString(", "))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = label }
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(Res.string.fingerprint),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = fingerprint.joinToString(" "),
            style = MaterialTheme.typography.titleMedium.mono(),
            modifier = Modifier.widthIn(max = 260.dp),
        )
    }
}

/** person / star / verified / block, "Trust level" and the level. Read as "Trust level: Verified, mutual favorite". */
@Composable
private fun TrustRow(trust: Trust) {
    val [icon, shown, spoken] = when (trust) {
        Trust.Unknown -> Triple(Res.drawable.ic_person, Res.string.profile_trust_unknown, Res.string.profile_trust_unknown)
        Trust.Favorite -> Triple(Res.drawable.ic_star, Res.string.profile_trust_favorite, Res.string.profile_trust_favorite)
        is Trust.Verified ->
            if (trust.mutualFavorite) {
                Triple(Res.drawable.ic_verified, Res.string.profile_trust_verified_mutual, Res.string.profile_trust_verified_mutual_a11y)
            } else {
                Triple(Res.drawable.ic_verified, Res.string.profile_trust_verified, Res.string.profile_trust_verified)
            }
        Trust.Blocked -> Triple(Res.drawable.ic_block, Res.string.profile_trust_blocked, Res.string.profile_trust_blocked)
    }
    val label = stringResource(Res.string.profile_trust_a11y, stringResource(spoken))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clearAndSetSemantics { contentDescription = label }
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(AppTokens.Size.icon),
        )
        Column {
            Text(
                text = stringResource(Res.string.profile_trust),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(stringResource(shown), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/**
 * wifi_tethering, the title and the line under it. Needs pairing: a button with a chevron (starts pairing). Paired:
 * the icon in primary. Not nearby: static.
 */
@Composable
private fun FastTransferRow(fast: FastTransfer, name: String, onClick: () -> Unit) {
    val title = stringResource(if (fast == FastTransfer.Paired) Res.string.profile_fast_available else Res.string.profile_fast_pair)
    val line = when (fast) {
        FastTransfer.NeedsPairing -> stringResource(Res.string.profile_fast_pair_needs, name)
        FastTransfer.Paired -> stringResource(Res.string.profile_fast_paired)
        FastTransfer.NotNearby -> stringResource(Res.string.profile_fast_when_nearby, name)
    }
    val label = stringResource(Res.string.profile_fast_a11y, title, line)
    val actionable = fast == FastTransfer.NeedsPairing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (actionable) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .clearAndSetSemantics { contentDescription = label }
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(Res.drawable.ic_wifi_tethering),
            contentDescription = null,
            tint = if (fast == FastTransfer.Paired) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(AppTokens.Size.icon),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actionable) {
            Icon(
                painter = painterResource(Res.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(AppTokens.Size.icon),
            )
        }
    }
}

/** "Block Sam" / "Unblock Sam" with the block icon, in the error colour. */
@Composable
private fun BlockPeerRow(row: BlockRow, name: String, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.error
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(Res.drawable.ic_block), contentDescription = null, tint = color, modifier = Modifier.size(AppTokens.Size.icon))
        Text(
            text = stringResource(if (row == BlockRow.Block) Res.string.profile_block else Res.string.profile_unblock, name),
            style = MaterialTheme.typography.bodyLarge,
            color = color,
        )
    }
}

private fun reachIcon(reach: Reach): DrawableResource = when (reach) {
    Reach.Nearby -> Res.drawable.ic_radar
    is Reach.ViaHops -> Res.drawable.ic_route
    is Reach.OutOfRange -> Res.drawable.ic_link_off
}

/** "Nearby", "Via 2 hops", "Out of range · seen 14:20". */
@Composable
private fun reachShown(reach: Reach): String = when (reach) {
    Reach.Nearby -> stringResource(Res.string.reach_nearby)
    is Reach.ViaHops -> pluralStringResource(Res.plurals.profile_reach_hops, reach.hops, reach.hops)
    is Reach.OutOfRange -> reach.lastSeen?.let { stringResource(Res.string.profile_reach_out_seen, it) }
        ?: stringResource(Res.string.reach_not_nearby)
}

/** As [reachShown], with a comma for the middle dot: "Out of range, seen 14:20". */
@Composable
private fun reachSpoken(reach: Reach): String = when (reach) {
    is Reach.OutOfRange -> reach.lastSeen?.let { stringResource(Res.string.profile_reach_out_seen_a11y, it) }
        ?: stringResource(Res.string.reach_not_nearby)
    else -> reachShown(reach)
}

@Composable
private fun ProfilePreview(
    state: PreviewProfileComponent.State,
    dark: Boolean,
    overlay: PreviewProfileComponent.Overlay? = null,
    verify: VerifyComponent.Step? = null,
) {
    AppTheme(darkTheme = dark) {
        ProfileContent(PreviewProfileComponent(state = state, overlay = overlay, verify = verify))
    }
}

@Preview
@Composable
private fun ProfileUnknownPreview() = ProfilePreview(PreviewProfileComponent.State.Unknown, dark = false)

@Preview
@Composable
private fun ProfileVerifiedDarkPreview() = ProfilePreview(PreviewProfileComponent.State.Verified, dark = true)

@Preview
@Composable
private fun ProfileFavoritePreview() = ProfilePreview(PreviewProfileComponent.State.Favorite, dark = false)

@Preview
@Composable
private fun ProfileOutOfRangeDarkPreview() = ProfilePreview(PreviewProfileComponent.State.OutOfRange, dark = true)

@Preview
@Composable
private fun ProfileBlockedPreview() = ProfilePreview(PreviewProfileComponent.State.Blocked, dark = false)

@Preview
@Composable
private fun ProfileMenuOpenPreview() =
    ProfilePreview(PreviewProfileComponent.State.FavoritePaired, dark = false, overlay = PreviewProfileComponent.Overlay.Menu)

@Preview
@Composable
private fun ProfileBlockConfirmDarkPreview() =
    ProfilePreview(PreviewProfileComponent.State.Favorite, dark = true, overlay = PreviewProfileComponent.Overlay.BlockConfirm)

@Preview
@Composable
private fun ProfileVerifyPagePreview() =
    ProfilePreview(PreviewProfileComponent.State.Favorite, dark = false, verify = PreviewVerifyComponent.COMPARE)

