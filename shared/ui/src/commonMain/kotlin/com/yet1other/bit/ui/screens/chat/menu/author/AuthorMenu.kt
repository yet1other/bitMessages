package com.yet1other.bit.ui.screens.chat.menu.author

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.chat.menu.author.AuthorMenuComponent
import com.yet1other.bit.resources.*
import com.yet1other.bit.ui.common.peerNameSpoken
import com.yet1other.bit.ui.common.peerNameText
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The author's menu (Live-states "Tap nickname"): a 232 dp dropdown at the name above the bubble (put it in the name's
 * Box), titled with the name for screen readers. Message privately (lock) and "Block Alex" (block).
 */
@Composable
internal fun AuthorMenu(component: AuthorMenuComponent) {
    val model by component.model.subscribeAsState()
    val colors = MaterialTheme.colorScheme
    val title = peerNameSpoken(model.name)
    DropdownMenu(
        expanded = true,
        onDismissRequest = component::onDismissed,
        modifier = Modifier.width(232.dp).semantics { paneTitle = title },
        shape = RoundedCornerShape(AppTokens.Corner.extraSmall),
        containerColor = colors.surfaceContainerHigh,
        shadowElevation = AppTokens.Elevation.level2,
    ) {
        DropdownMenuItem(
            text = { Text(stringResource(Res.string.live_action_message_privately), style = MaterialTheme.typography.bodyLarge) },
            onClick = component::onMessagePrivatelyClicked,
            leadingIcon = {
                Icon(painterResource(Res.drawable.ic_lock), contentDescription = null, modifier = Modifier.size(AppTokens.Size.icon))
            },
            colors = MenuDefaults.itemColors(textColor = colors.onSurface, leadingIconColor = colors.onSurfaceVariant),
            contentPadding = PaddingValues(horizontal = 12.dp),
        )
        DropdownMenuItem(
            text = { Text(stringResource(Res.string.profile_block, peerNameText(model.name)), style = MaterialTheme.typography.bodyLarge) },
            onClick = component::onBlockClicked,
            leadingIcon = {
                Icon(painterResource(Res.drawable.ic_block), contentDescription = null, modifier = Modifier.size(AppTokens.Size.icon))
            },
            colors = MenuDefaults.itemColors(textColor = colors.onSurface, leadingIconColor = colors.onSurfaceVariant),
            contentPadding = PaddingValues(horizontal = 12.dp),
        )
    }
}
