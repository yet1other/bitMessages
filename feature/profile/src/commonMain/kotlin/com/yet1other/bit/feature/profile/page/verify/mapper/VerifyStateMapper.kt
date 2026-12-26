package com.yet1other.bit.feature.profile.page.verify.mapper

import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Camera
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.CameraAccess
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.SafetyNumberState
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyAction
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyResult
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStore
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStore.Step
import com.yet1other.bit.feature.verify.toVerify

internal fun VerifyStore.State.toModel(): VerifyComponent.Model {
    val about = (step as? Step.Result)?.about ?: peer
    val shown = when (val now = step) {
        Step.Scan -> VerifyComponent.Step.Scan(
            when (camera) {
                CameraAccess.Allowed -> Camera.Allowed
                CameraAccess.Refused, CameraAccess.Missing -> Camera.Refused
                CameraAccess.Failed -> Camera.Failed
                null -> Camera.Asking
            },
        )
        Step.MyCode -> VerifyComponent.Step.MyCode(myCode?.let { VerifyComponent.ShownCode(it.text, it.fingerprint) })
        is Step.Compare -> VerifyComponent.Step.Compare(
            now.number?.let { SafetyNumberState.Ready(it.groups) } ?: if (now.loaded) SafetyNumberState.NoKeys else SafetyNumberState.Loading,
        )
        is Step.Waiting -> VerifyComponent.Step.Waiting(now.checkCode?.groups)
        is Step.Result -> VerifyComponent.Step.Result(
            now.result,
            other = now.other?.name,
            withCodes = now.other != null || (about != null && about.id != id),
            markStays = now.markStays,
        )
    }
    return VerifyComponent.Model(
        peer = about?.toVerify() ?: id.toVerify(),
        step = shown,
        canScan = camera != CameraAccess.Missing,
        // The chat is the one of the page.
        actions = shown.actions().filter { it != VerifyAction.MessagePeer || about == null || about.id == id },
    )
}

/** The design's buttons, primary first. */
internal fun VerifyComponent.Step.actions(): List<VerifyAction> = when (this) {
    is VerifyComponent.Step.Scan, is VerifyComponent.Step.MyCode -> emptyList()
    is VerifyComponent.Step.Compare ->
        if (number is SafetyNumberState.Ready) listOf(VerifyAction.TheyMatch, VerifyAction.TheyDoNotMatch) else emptyList()
    is VerifyComponent.Step.Waiting -> listOf(VerifyAction.Cancel)
    is VerifyComponent.Step.Result -> when (result) {
        VerifyResult.VerifiedEachOther, VerifyResult.YouVerified -> listOf(VerifyAction.Done, VerifyAction.MessagePeer)
        VerifyResult.TheySawDifferentCode, VerifyResult.Mismatch -> listOf(VerifyAction.TryAgain, VerifyAction.Cancel, VerifyAction.BlockPeer)
        VerifyResult.CodesDifferent -> listOf(VerifyAction.ShowMyCodeAgain, VerifyAction.Cancel, VerifyAction.BlockPeer)
        VerifyResult.AnswerTooLate -> listOf(VerifyAction.ShowMyCodeAgain, VerifyAction.Cancel)
        VerifyResult.Blocked -> listOf(VerifyAction.Done)
        VerifyResult.OtherPerson, VerifyResult.NotACode, VerifyResult.Yours, VerifyResult.NotNear, VerifyResult.TooOld,
        VerifyResult.NoAnswer, VerifyResult.NotStored,
        -> listOf(VerifyAction.TryAgain, VerifyAction.Cancel)
    }
}
