package com.yet1other.bit.feature.onboarding.mapper

import com.yet1other.bit.domain.peer.avatarInitial
import com.yet1other.bit.feature.onboarding.OnboardingComponent
import com.yet1other.bit.feature.onboarding.OnboardingComponent.Step
import com.yet1other.bit.feature.onboarding.store.OnboardingStore

internal fun OnboardingStore.State.toModel() = OnboardingComponent.Model(
    step = step,
    stepNumber = when (step) {
        Step.Welcome -> 1
        Step.HowItWorks -> 2
        Step.Permissions, Step.BluetoothRefused, Step.LocationOff -> 3
        Step.Identity, Step.MyQrCode -> 4
    },
    canGoBack = step != Step.Welcome,
    nickname = nickname,
    nicknameError = nicknameError,
    initial = avatarInitial(nickname),
    avatar = avatar ?: keys?.defaultAvatar,
    fingerprint = keys?.fingerprint.orEmpty(),
    busy = busy,
)
