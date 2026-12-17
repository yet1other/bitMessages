package com.yet1other.bit.feature.tab.settings.page.backgrounds

import com.arkivanov.decompose.Child
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.settings.ChatBackground
import com.yet1other.bit.feature.tab.settings.page.backgrounds.preview.BackgroundPreviewComponent

/** For Compose previews and UI tests: [current] in use; [preview] opens the full-screen preview of a background. */
class PreviewChatBackgroundsComponent(
    current: ChatBackground = ChatBackground.Ridges,
    preview: ChatBackground? = null,
) : ChatBackgroundsComponent {

    private val state = MutableValue(ChatBackgroundsComponent.Model(current = current))
    override val model: Value<ChatBackgroundsComponent.Model> = state

    private val slot = MutableValue(preview?.let(::slotOf) ?: ChildSlot<Any, BackgroundPreviewComponent>())
    override val previewSlot: Value<ChildSlot<*, BackgroundPreviewComponent>> = slot

    override fun onBackgroundClicked(background: ChatBackground) {
        slot.value = slotOf(background)
    }

    override fun onPreviewDismissed() {
        slot.value = ChildSlot()
    }

    override fun onBackClicked() = Unit

    private fun slotOf(background: ChatBackground): ChildSlot<Any, BackgroundPreviewComponent> =
        ChildSlot(Child.Created(configuration = background, instance = Preview(background)))

    private inner class Preview(override val background: ChatBackground) : BackgroundPreviewComponent {
        override fun onSetClicked() {
            state.value = state.value.copy(current = background)
            onPreviewDismissed()
        }

        override fun onCancelClicked() = onPreviewDismissed()
    }
}
