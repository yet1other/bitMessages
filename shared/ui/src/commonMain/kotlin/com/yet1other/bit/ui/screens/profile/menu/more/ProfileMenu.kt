package com.yet1other.bit.ui.screens.profile.menu.more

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
import com.yet1other.bit.feature.profile.menu.more.PreviewProfileMenuComponent
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent
import com.yet1other.bit.feature.profile.menu.more.ProfileMenuComponent.ProfileMenuItem
import com.yet1other.bit.resources.*
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.ic_gpp_bad
import com.yet1other.bit.resources.profile_menu_unverify
import com.yet1other.bit.ui.common.CircleIconButton
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The profile's more-options menu (Profile.dc.html "menu-paired"): "Remove verification", link_off "Unpair fast transfer". An M3 menu on
 * surface-container-high with extra-small corners, at least 232 dp wide. It anchors to its parent: ProfileContent
 * calls it inside the Box of the More button.
 */
@Composable
internal fun ProfileMenu(component: ProfileMenuComponent, modifier: Modifier = Modifier) {
    val model by component.model.subscribeAsState()
    DropdownMenu(
        expanded = true,
        onDismissRequest = component::onDismissed,
        modifier = modifier.widthIn(min = 232.dp),
        shape = MaterialTheme.shapes.extraSmall,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = AppTokens.Elevation.level2,
    ) {
        model.items.forEach { item ->
            val [label, icon] = when (item) {
                ProfileMenuItem.RemoveVerification -> Res.string.profile_menu_unverify to Res.drawable.ic_gpp_bad
                ProfileMenuItem.UnpairFastTransfer -> Res.string.profile_menu_unpair to Res.drawable.ic_link_off
            }
            DropdownMenuItem(
                text = { Text(stringResource(label), style = MaterialTheme.typography.bodyLarge) },
                onClick = { component.onItemClicked(item) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(icon),
                        contentDescription = null,
                        modifier = Modifier.size(AppTokens.Size.icon),
                    )
                },
                colors = MenuDefaults.itemColors(leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }
    }
}

@Composable
private fun ProfileMenuPreviewFrame(dark: Boolean) {
    AppTheme(darkTheme = dark) {
        Box(contentAlignment = Alignment.TopEnd) {
            CircleIconButton(
                painter = painterResource(Res.drawable.ic_more_vert),
                contentDescription = stringResource(Res.string.common_more_options),
                onClick = {},
            )
            ProfileMenu(PreviewProfileMenuComponent(ProfileMenuItem.entries))
        }
    }
}

@Preview
@Composable
private fun ProfileMenuLightPreview() = ProfileMenuPreviewFrame(dark = false)

@Preview
@Composable
private fun ProfileMenuDarkPreview() = ProfileMenuPreviewFrame(dark = true)
