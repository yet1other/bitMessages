package com.yet1other.bit.feature.tab.settings.page.network.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.storage.storing
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

/**
 * A toggle writes the setting; the state follows the stored value, so it never shows a choice that was not saved. The
 * same setting changes from the mesh notification. Who owns the mesh follows it (core:data), not this store.
 */
@Inject
internal class NetworkStoreFactory(
    private val storeFactory: StoreFactory,
    private val settings: SettingsRepository,
) {
    fun create(): NetworkStore =
        object : NetworkStore, Store<NetworkStore.Intent, NetworkStore.State, NetworkStore.Label> by storeFactory.create(
            name = "NetworkStore",
            initialState = NetworkStore.State(),
            bootstrapper = SimpleBootstrapper(NetworkStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl :
        CoroutineExecutor<NetworkStore.Intent, NetworkStore.Action, NetworkStore.State, NetworkStore.Msg, NetworkStore.Label>() {

        override fun executeAction(action: NetworkStore.Action) {
            when (action) {
                NetworkStore.Action.Observe ->
                    scope.launch { settings.backgroundMesh.collect { dispatch(NetworkStore.Msg.BackgroundLoaded(it)) } }
            }
        }

        override fun executeIntent(intent: NetworkStore.Intent) {
            when (intent) {
                NetworkStore.Intent.ToggleBackground -> {
                    val on = !state().background
                    scope.launch {
                        storing(onNotStored = { publish(NetworkStore.Label.NotSaved) }) { settings.setBackgroundMesh(on) }
                    }
                }
            }
        }
    }

    private object ReducerImpl : Reducer<NetworkStore.State, NetworkStore.Msg> {
        override fun NetworkStore.State.reduce(msg: NetworkStore.Msg): NetworkStore.State =
            when (msg) {
                is NetworkStore.Msg.BackgroundLoaded -> copy(background = msg.on)
            }
    }
}
