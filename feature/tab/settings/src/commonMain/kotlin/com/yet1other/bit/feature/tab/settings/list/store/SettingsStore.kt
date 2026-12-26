package com.yet1other.bit.feature.tab.settings.list.store

import com.arkivanov.mvikotlin.core.store.Store
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.ThemeMode

internal interface SettingsStore : Store<SettingsStore.Intent, SettingsStore.State, SettingsStore.Label> {

    sealed interface Intent {
        data object ToggleFingerprint : Intent
        data class SetAvatar(val avatar: Avatar) : Intent
    }

    data class State(
        val identity: MyIdentity? = null,
        val theme: ThemeMode = ThemeMode.System,
        val readReceipts: Boolean = true,
        val liveHistory: LiveHistory = LiveHistory.ClearOnLeave,
        val notificationsAllowed: Boolean = false,
        val notifyMessages: Boolean = true,
        val textOnLockScreen: Boolean = false,
        val backgroundMesh: Boolean = true,
        val fingerprintOpen: Boolean = false,
        /** How many peers are blocked. */
        val blocked: Int = 0,
        /** How many are verified. */
        val verified: Int = 0,
    )

    sealed interface Label {
        /** The phone could not store the change; the state still shows what is stored. */
        data object NotSaved : Label
    }

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class IdentityLoaded(val identity: MyIdentity?) : Msg
        data class ThemeLoaded(val theme: ThemeMode) : Msg
        data class ReadReceiptsLoaded(val on: Boolean) : Msg
        data class LiveHistoryLoaded(val history: LiveHistory) : Msg
        data class NotificationPermissionRead(val allowed: Boolean) : Msg
        data class NotifyMessagesLoaded(val on: Boolean) : Msg
        data class TextOnLockScreenLoaded(val on: Boolean) : Msg
        data class BackgroundMeshLoaded(val on: Boolean) : Msg
        data class BlockedLoaded(val count: Int) : Msg
        data class VerifiedLoaded(val count: Int) : Msg
        data object FingerprintToggled : Msg
    }
}
