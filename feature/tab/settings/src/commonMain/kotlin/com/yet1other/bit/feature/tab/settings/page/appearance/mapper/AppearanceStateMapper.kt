package com.yet1other.bit.feature.tab.settings.page.appearance.mapper

import com.yet1other.bit.feature.tab.settings.page.appearance.AppearanceComponent
import com.yet1other.bit.feature.tab.settings.page.appearance.store.AppearanceStore

internal fun AppearanceStore.State.toModel() = AppearanceComponent.Model(
    theme = theme,
    pureBlack = appearance.pureBlack,
    wallpaperColors = appearance.wallpaperColors,
    palette = appearance.palette,
    messageTextSize = appearance.messageTextSize,
    chatBackground = appearance.chatBackground,
)
