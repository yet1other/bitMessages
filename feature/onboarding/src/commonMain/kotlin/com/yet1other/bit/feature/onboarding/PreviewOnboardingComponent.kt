package com.yet1other.bit.feature.onboarding

import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.domain.peer.Avatar
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** For Compose previews and UI tests. */
class PreviewOnboardingComponent(
    step: OnboardingComponent.Step = OnboardingComponent.Step.Welcome,
    avatar: Avatar = Avatar.Shape(index = 19, color = 15),
) : OnboardingComponent {
    override val model: Value<OnboardingComponent.Model> = MutableValue(
        OnboardingComponent.Model(
            step = step,
            stepNumber = 1,
            canGoBack = step != OnboardingComponent.Step.Welcome,
            nickname = "Ruslan",
            nicknameError = null,
            initial = "R",
            avatar = avatar,
            fingerprint = "3F2A 9C1E 77B0 D45A 0E8C 21F7 B9A3 6D0C",
            busy = false,
        ),
    )
    override val notSaved: Flow<Unit> = emptyFlow()
    override val sheetSlot: Value<ChildSlot<*, OnboardingComponent.Sheet>> =
        MutableValue(ChildSlot<Nothing, OnboardingComponent.Sheet>())

    override fun onPrimaryClicked() = Unit
    override fun onSecondaryClicked() = Unit
    override fun onBackClicked() = Unit
    override fun onNicknameChanged(text: String) = Unit
    override fun onAvatarClicked() = Unit
}
