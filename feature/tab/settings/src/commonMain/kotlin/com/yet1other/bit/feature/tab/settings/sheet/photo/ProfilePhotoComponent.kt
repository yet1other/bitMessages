package com.yet1other.bit.feature.tab.settings.sheet.photo

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.Value

/**
 * The "Profile photo" sheet from the avatar on the identity card: Take photo, Choose from gallery, and Remove photo
 * when there is one; the note "People near you see it, also those you blocked." (ADR-060) A picked photo goes on to
 * the crop page ([com.yet1other.bit.feature.tab.settings.page.avatar.AvatarCropComponent]).
 *
 * Beyond the code: profile photos come with ADR-016 (M7: 128 × 128 px, 8 KB, sent to peers). There is no Default;
 * SettingsComponent.Model.canEditPhoto stays false until then.
 */
interface ProfilePhotoComponent {
    val model: Value<Model>

    fun onTakePhotoClicked()

    fun onChooseFromGalleryClicked()

    /** Initials come back at once. Only when [Model.hasPhoto]. */
    fun onRemovePhotoClicked()

    data class Model(
        val hasPhoto: Boolean,
        /** False on a device without a camera. */
        val canTakePhoto: Boolean,
    )

    sealed interface Output {
        data object TakePhoto : Output
        data object ChooseFromGallery : Output
        data object Removed : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): ProfilePhotoComponent
    }
}
