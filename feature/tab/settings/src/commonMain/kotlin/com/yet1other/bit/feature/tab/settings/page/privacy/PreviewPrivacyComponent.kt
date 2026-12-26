package com.yet1other.bit.feature.tab.settings.page.privacy

import com.arkivanov.decompose.Child
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.PreviewBlockedPeersComponent
import com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.PreviewVerifiedPeersComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** For Compose previews and UI tests: read receipts on, 1 blocked, 2 verified. [blockedOpen]: the list sheet. */
class PreviewPrivacyComponent(blockedOpen: Boolean = false) : PrivacyComponent {
    private val state = MutableValue(
        PrivacyComponent.Model(
            readReceipts = true,
            typingIndicator = true,
            eraseSaved = true,
            blocked = 1,
            verified = 2,
        ),
    )
    override val model: Value<PrivacyComponent.Model> = state
    override val notSaved: Flow<Unit> = emptyFlow()

    private val sheet = MutableValue(if (blockedOpen) blockedSheet() else ChildSlot<Any, PrivacyComponent.Sheet>())
    override val sheetSlot: Value<ChildSlot<*, PrivacyComponent.Sheet>> = sheet

    override fun onReadReceiptsToggled() {
        state.value = state.value.copy(readReceipts = !state.value.readReceipts)
    }

    override fun onTypingIndicatorToggled() {
        state.value = state.value.copy(typingIndicator = !state.value.typingIndicator)
    }

    override fun onEraseSavedToggled() {
        state.value = state.value.copy(eraseSaved = !state.value.eraseSaved)
    }

    override fun onBlockedClicked() {
        sheet.value = blockedSheet()
    }

    override fun onVerifiedClicked() {
        sheet.value = ChildSlot(
            Child.Created(
                configuration = "verified",
                instance = PrivacyComponent.Sheet.Verified(PreviewVerifiedPeersComponent { sheet.value = ChildSlot() }),
            ),
        )
    }

    override fun onBackClicked() = Unit

    private fun blockedSheet(): ChildSlot<Any, PrivacyComponent.Sheet> = ChildSlot(
        Child.Created(
            configuration = "blocked",
            instance = PrivacyComponent.Sheet.Blocked(PreviewBlockedPeersComponent(count = 1) { sheet.value = ChildSlot() }),
        ),
    )
}
