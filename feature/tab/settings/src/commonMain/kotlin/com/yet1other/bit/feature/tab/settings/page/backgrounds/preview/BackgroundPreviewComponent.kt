package com.yet1other.bit.feature.tab.settings.page.backgrounds.preview

import com.yet1other.bit.domain.settings.ChatBackground

/** C21 Preview: a sample chat on [background] with Cancel and Set background. */
interface BackgroundPreviewComponent {
    val background: ChatBackground

    fun onSetClicked()

    fun onCancelClicked()
}

/** For Compose previews and UI tests. */
class PreviewBackgroundPreviewComponent(
    override val background: ChatBackground = ChatBackground.Aurora,
) : BackgroundPreviewComponent {
    override fun onSetClicked() = Unit
    override fun onCancelClicked() = Unit
}
