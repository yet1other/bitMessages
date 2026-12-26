package com.yet1other.bit.ui.screens.tab.settings.sheet.photo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.yet1other.bit.feature.tab.settings.sheet.photo.PreviewProfilePhotoComponent
import com.yet1other.bit.feature.tab.settings.sheet.photo.ProfilePhotoComponent
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.resources.AppTokens
import com.yet1other.bit.resources.Res
import com.yet1other.bit.resources.ic_delete
import com.yet1other.bit.resources.ic_photo_camera
import com.yet1other.bit.resources.ic_photo_library
import com.yet1other.bit.resources.settings_photo_gallery
import com.yet1other.bit.resources.settings_photo_note
import com.yet1other.bit.resources.settings_photo_remove
import com.yet1other.bit.resources.settings_photo_take
import com.yet1other.bit.resources.settings_photo_title
import com.yet1other.bit.ui.common.AppModalBottomSheet
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The "Profile photo" sheet from the avatar on the identity card: Take photo (with a camera), Choose from gallery,
 * Remove photo (when there is one) and "People near you see it, also those you blocked."
 * [onDismissRequest]: the parent's sheet slot closes it (the component has no dismiss of its own).
 */
@Composable
internal fun ProfilePhotoSheet(component: ProfilePhotoComponent, onDismissRequest: () -> Unit) {
    AppModalBottomSheet(onDismissRequest = onDismissRequest) {
        ProfilePhotoSheetBody(component)
    }
}

@Composable
private fun ColumnScope.ProfilePhotoSheetBody(component: ProfilePhotoComponent) {
    val model by component.model.subscribeAsState()

    Text(
        text = stringResource(Res.string.settings_photo_title),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier
            .padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
            .semantics { heading() },
    )
    if (model.canTakePhoto) {
        SheetAction(painterResource(Res.drawable.ic_photo_camera), stringResource(Res.string.settings_photo_take), component::onTakePhotoClicked)
    }
    SheetAction(
        icon = painterResource(Res.drawable.ic_photo_library),
        label = stringResource(Res.string.settings_photo_gallery),
        onClick = component::onChooseFromGalleryClicked,
    )
    if (model.hasPhoto) {
        SheetAction(painterResource(Res.drawable.ic_delete), stringResource(Res.string.settings_photo_remove), component::onRemovePhotoClicked)
    }
    Text(
        text = stringResource(Res.string.settings_photo_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 24.dp),
    )
}

/** A 56 dp row: icon and body-large label; the whole row is the button. */
@Composable
private fun SheetAction(icon: Painter, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(AppTokens.Size.icon),
        )
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

/** The sheet's body on a surface (a modal sheet does not render in a static preview). */
@Composable
private fun SheetPreview(hasPhoto: Boolean) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(top = 24.dp)) { ProfilePhotoSheetBody(PreviewProfilePhotoComponent(hasPhoto)) }
    }
}

@Preview
@Composable
private fun ProfilePhotoSheetLightPreview() {
    AppTheme(darkTheme = false) { SheetPreview(hasPhoto = false) }
}

@Preview
@Composable
private fun ProfilePhotoSheetDarkPreview() {
    AppTheme(darkTheme = true) { SheetPreview(hasPhoto = true) }
}
