package com.yet1other.bit.feature.tab.settings.page.backgrounds

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.feature.tab.settings.page.backgrounds.preview.BackgroundPreviewComponent

/**
 * C21 Chat backgrounds, opened from More backgrounds on Appearance: every background as a big tile, like a photo
 * gallery, the one in use marked. A tile opens its full-screen preview in [previewSlot]; Set background there
 * stores it and leaves with [Output.BackgroundSet], Cancel goes back to the gallery.
 */
interface ChatBackgroundsComponent {
    val model: Value<Model>

    val previewSlot: Value<ChildSlot<*, BackgroundPreviewComponent>>

    fun onBackgroundClicked(background: ChatBackground)

    fun onPreviewDismissed()

    fun onBackClicked()

    /** [backgrounds] in the design's order, None last. */
    data class Model(
        val current: ChatBackground,
        val backgrounds: List<ChatBackground> = Order,
    )

    sealed interface Output {
        data object Back : Output

        /** A background was set from the preview: back to Appearance, which confirms it. */
        data object BackgroundSet : Output
    }

    fun interface Factory {
        operator fun invoke(componentContext: ComponentContext, onOutput: (Output) -> Unit): ChatBackgroundsComponent
    }

    companion object {
        val Order: List<ChatBackground> = ChatBackground.entries.filter { it != ChatBackground.None } + ChatBackground.None
    }
}
