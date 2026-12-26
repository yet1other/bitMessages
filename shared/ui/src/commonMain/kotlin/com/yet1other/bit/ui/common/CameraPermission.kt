package com.yet1other.bit.ui.common

import androidx.compose.runtime.Composable
import dev.brewkits.grant.AppGrant
import dev.brewkits.grant.GrantManager
import dev.brewkits.grant.GrantStatus

/** Whether the app may use the camera, through Grant (ADR-056). Main thread. */
@Composable
internal expect fun rememberCameraPermission(): CameraPermission

internal class CameraPermission(private val grants: GrantManager, private val hasCamera: Boolean) {

    enum class State {
        /** Also while the system's question is up. */
        NotAsked,
        Allowed,
        Refused,

        /** The phone has no camera. */
        Missing,
    }

    private var asking = false

    /** Never asks. Read it again each time the app comes back: the user can change it in the system settings. */
    suspend fun current(): State = when {
        !hasCamera -> State.Missing
        asking -> State.NotAsked
        else -> grants.checkStatus(AppGrant.CAMERA).toState()
    }

    /** Asks unless it is allowed already. After a refusal for good the system asks nothing and this answers [State.Refused]. */
    suspend fun request(): State {
        if (!hasCamera) return State.Missing
        asking = true
        try {
            if (grants.checkStatus(AppGrant.CAMERA).toState() == State.Allowed) return State.Allowed
            // No answer is no permission.
            return grants.request(AppGrant.CAMERA).toState().takeIf { it == State.Allowed } ?: State.Refused
        } finally {
            asking = false
        }
    }

    /** The system settings of the app. */
    fun openSettings() = grants.openSettings()

    private fun GrantStatus.toState(): State = when (this) {
        GrantStatus.GRANTED -> State.Allowed
        GrantStatus.NOT_DETERMINED, GrantStatus.BUSY -> State.NotAsked
        GrantStatus.DENIED, GrantStatus.DENIED_ALWAYS, GrantStatus.PARTIAL_GRANTED -> State.Refused
    }
}
