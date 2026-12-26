package com.yet1other.bit.feature.tab.settings.page.privacy.mapper

import com.yet1other.bit.feature.tab.settings.page.privacy.PrivacyComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.store.PrivacyStore

/** No Verified section until verification exists (M5). */
internal fun PrivacyStore.State.toModel() = PrivacyComponent.Model(
    readReceipts = readReceipts,
    typingIndicator = typingIndicator,
    eraseSaved = eraseSaved,
    blocked = blocked,
    verified = emptyList(),
)
