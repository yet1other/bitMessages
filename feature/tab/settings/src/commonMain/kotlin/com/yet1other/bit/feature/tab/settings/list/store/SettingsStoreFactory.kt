package com.yet1other.bit.feature.tab.settings.list.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.settings.SettingsRepository
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

@Inject
internal class SettingsStoreFactory(
    private val storeFactory: StoreFactory,
    private val identity: IdentityRepository,
    private val settings: SettingsRepository,
) {
    fun create(): SettingsStore =
        object : SettingsStore, Store<SettingsStore.Intent, SettingsStore.State, Nothing> by storeFactory.create(
            name = "SettingsStore",
            initialState = SettingsStore.State(),
            bootstrapper = SimpleBootstrapper(SettingsStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl :
        CoroutineExecutor<SettingsStore.Intent, SettingsStore.Action, SettingsStore.State, SettingsStore.Msg, Nothing>() {

        override fun executeAction(action: SettingsStore.Action) {
            when (action) {
                SettingsStore.Action.Observe -> {
                    scope.launch {
                        identity.state.collect {
                            dispatch(SettingsStore.Msg.IdentityLoaded((it as? IdentityState.Ready)?.identity))
                        }
                    }
                    scope.launch { settings.theme.collect { dispatch(SettingsStore.Msg.ThemeLoaded(it)) } }
                    scope.launch { settings.readReceipts.collect { dispatch(SettingsStore.Msg.ReadReceiptsLoaded(it)) } }
                    scope.launch { settings.liveHistory.collect { dispatch(SettingsStore.Msg.LiveHistoryLoaded(it)) } }
                }
            }
        }

        override fun executeIntent(intent: SettingsStore.Intent) {
            when (intent) {
                SettingsStore.Intent.ToggleFingerprint -> dispatch(SettingsStore.Msg.FingerprintToggled)
            }
        }
    }

    private object ReducerImpl : Reducer<SettingsStore.State, SettingsStore.Msg> {
        override fun SettingsStore.State.reduce(msg: SettingsStore.Msg): SettingsStore.State =
            when (msg) {
                is SettingsStore.Msg.IdentityLoaded -> copy(identity = msg.identity)
                is SettingsStore.Msg.ThemeLoaded -> copy(theme = msg.theme)
                is SettingsStore.Msg.ReadReceiptsLoaded -> copy(readReceipts = msg.on)
                is SettingsStore.Msg.LiveHistoryLoaded -> copy(liveHistory = msg.history)
                SettingsStore.Msg.FingerprintToggled -> copy(fingerprintOpen = !fingerprintOpen)
            }
    }
}
