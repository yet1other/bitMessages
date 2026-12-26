package com.yet1other.bit.ui.screens.chat.menu.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.chat.menu.chat.ChatMenuComponent
import com.yet1other.bit.feature.chat.menu.chat.ChatMenuComponent.ChatMenuItem
import com.yet1other.bit.feature.chat.menu.chat.PreviewChatMenuComponent
import com.yet1other.bit.resources.*
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.ui.common.CircleIconButton
import com.yet1other.bit.ui.common.peerNameText
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The chat's more-options menu (Chat.dc.html "menu", "muted-menu"): View profile, Search, Mute or Unmute, Clear history on
 * this phone (error colour), Block or Unblock with the name. An M3 menu on surface-container-high with large corners, at least 248 dp wide.
 *
 * It is a [DropdownMenu], so it opens under its parent's bounds: call it inside the Box that holds the More button.
 * The theme's motion scheme scales it in; under reduce motion it only fades.
 */
@Composable
internal fun ChatMenu(component: ChatMenuComponent, modifier: Modifier = Modifier) {
    val model by component.model.subscribeAsState()
    DropdownMenu(
        expanded = true,
        onDismissRequest = component::onDismissed,
        modifier = modifier.widthIn(min = 248.dp),
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = AppTokens.Elevation.level2,
    ) {
        model.items.forEach { item ->
            val error = item == ChatMenuItem.ClearHistory
            DropdownMenuItem(
                text = { Text(label(item, model.peer), style = MaterialTheme.typography.bodyLarge) },
                onClick = { component.onItemClicked(item) },
                leadingIcon = {
                    Icon(painterResource(item.icon), contentDescription = null, modifier = Modifier.size(AppTokens.Size.icon))
                },
                colors = if (error) {
                    MenuDefaults.itemColors(
                        textColor = MaterialTheme.colorScheme.error,
                        leadingIconColor = MaterialTheme.colorScheme.error,
                    )
                } else {
                    MenuDefaults.itemColors(leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant)
                },
            )
        }
    }
}

@Composable
private fun label(item: ChatMenuItem, peer: PeerName?): String = when (item) {
    ChatMenuItem.ViewProfile -> stringResource(Res.string.chatsheet_menu_view_profile)
    ChatMenuItem.Search -> stringResource(Res.string.chatsheet_menu_search)
    ChatMenuItem.Mute -> stringResource(Res.string.chatsheet_menu_mute)
    ChatMenuItem.Unmute -> stringResource(Res.string.chatsheet_menu_unmute)
    ChatMenuItem.ClearHistory -> stringResource(Res.string.chatsheet_menu_clear_history)
    ChatMenuItem.Block -> stringResource(Res.string.profile_block, peer?.let { peerNameText(it) }.orEmpty())
    ChatMenuItem.Unblock -> stringResource(Res.string.profile_unblock, peer?.let { peerNameText(it) }.orEmpty())
}

private val ChatMenuItem.icon: DrawableResource
    get() = when (this) {
        ChatMenuItem.ViewProfile -> Res.drawable.ic_person
        ChatMenuItem.Search -> Res.drawable.ic_search
        ChatMenuItem.Mute -> Res.drawable.ic_notifications_off
        ChatMenuItem.Unmute -> Res.drawable.ic_notifications_active
        ChatMenuItem.ClearHistory -> Res.drawable.ic_delete_sweep
        ChatMenuItem.Block, ChatMenuItem.Unblock -> Res.drawable.ic_block
    }

@Composable
private fun ChatMenuPreviewFrame(dark: Boolean, muted: Boolean) {
    AppTheme(darkTheme = dark) {
        Box(contentAlignment = Alignment.TopEnd) {
            CircleIconButton(
                painter = painterResource(Res.drawable.ic_more_vert),
                contentDescription = stringResource(Res.string.common_more_options),
                onClick = {},
            )
            ChatMenu(PreviewChatMenuComponent(muted = muted))
        }
    }
}

@Preview
@Composable
private fun ChatMenuLightPreview() = ChatMenuPreviewFrame(dark = false, muted = false)

@Preview
@Composable
private fun ChatMenuDarkMutedPreview() = ChatMenuPreviewFrame(dark = true, muted = true)
