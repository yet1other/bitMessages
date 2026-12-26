package com.yet1other.bit.feature.tab.settings.page.privacy.mapper

import com.yet1other.bit.feature.tab.settings.page.privacy.PrivacyComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.store.PrivacyStore

internal fun PrivacyStore.State.toModel() = PrivacyComponent.Model(
    readReceipts = readReceipts,
    typingIndicator = typingIndicator,
    eraseSaved = eraseSaved,
    blocked = blocked,
    verified = verified,
)
