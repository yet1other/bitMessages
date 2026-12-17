package com.yet1other.bit.feature.tab.settings.list.store

import com.arkivanov.mvikotlin.core.store.Store
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.settings.LiveHistory
import com.yet1other.bit.domain.settings.ThemeMode

internal interface SettingsStore : Store<SettingsStore.Intent, SettingsStore.State, Nothing> {

    sealed interface Intent {
        data object ToggleFingerprint : Intent
    }

    data class State(
        val identity: MyIdentity? = null,
        val theme: ThemeMode = ThemeMode.System,
        val readReceipts: Boolean = true,
        val liveHistory: LiveHistory = LiveHistory.ClearOnLeave,
        val fingerprintOpen: Boolean = false,
    )

    sealed interface Action {
        data object Observe : Action
    }

    sealed interface Msg {
        data class IdentityLoaded(val identity: MyIdentity?) : Msg
        data class ThemeLoaded(val theme: ThemeMode) : Msg
        data class ReadReceiptsLoaded(val on: Boolean) : Msg
        data class LiveHistoryLoaded(val history: LiveHistory) : Msg
        data object FingerprintToggled : Msg
    }
}
