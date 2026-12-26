package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.verified.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.verify.VerificationRepository
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

@Inject
internal class VerifiedPeersStoreFactory(
    private val storeFactory: StoreFactory,
    private val verification: VerificationRepository,
) {
    fun create(): VerifiedPeersStore =
        object : VerifiedPeersStore, Store<Nothing, VerifiedPeersStore.State, Nothing> by storeFactory.create(
            name = "VerifiedPeersStore",
            initialState = VerifiedPeersStore.State(),
            bootstrapper = SimpleBootstrapper(VerifiedPeersStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl : CoroutineExecutor<Nothing, VerifiedPeersStore.Action, VerifiedPeersStore.State, VerifiedPeersStore.Msg, Nothing>() {

        override fun executeAction(action: VerifiedPeersStore.Action) {
            when (action) {
                VerifiedPeersStore.Action.Observe -> scope.launch {
                    // As everywhere: the mark of a blocked person stays stored and does not show.
                    verification.verified.collect { all -> dispatch(VerifiedPeersStore.Msg.Loaded(all.filterNot { it.peer.blocked })) }
                }
            }
        }
    }

    private object ReducerImpl : Reducer<VerifiedPeersStore.State, VerifiedPeersStore.Msg> {
        override fun VerifiedPeersStore.State.reduce(msg: VerifiedPeersStore.Msg): VerifiedPeersStore.State =
            when (msg) {
                is VerifiedPeersStore.Msg.Loaded -> copy(verified = msg.verified)
            }
    }
}
