package com.yet1other.bit.feature.tab.settings.page.privacy.sheet.blocked.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.peer.PeerId
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The list follows what is stored, so it never shows a change that was not saved. */
@Inject
internal class BlockedPeersStoreFactory(
    private val storeFactory: StoreFactory,
    private val blocks: BlockRepository,
) {
    fun create(): BlockedPeersStore =
        object : BlockedPeersStore, Store<BlockedPeersStore.Intent, BlockedPeersStore.State, BlockedPeersStore.Label> by storeFactory.create(
            name = "BlockedPeersStore",
            initialState = BlockedPeersStore.State(),
            bootstrapper = SimpleBootstrapper(BlockedPeersStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl :
        CoroutineExecutor<BlockedPeersStore.Intent, BlockedPeersStore.Action, BlockedPeersStore.State, BlockedPeersStore.Msg, BlockedPeersStore.Label>() {

        /** Runs for [UNBLOCK_PAUSE_MS] after a tap: a second one falls on the row that took the place of the first. */
        private var pause: Job? = null

        override fun executeAction(action: BlockedPeersStore.Action) {
            when (action) {
                BlockedPeersStore.Action.Observe -> scope.launch { blocks.blocked.collect { dispatch(BlockedPeersStore.Msg.Loaded(it)) } }
            }
        }

        override fun executeIntent(intent: BlockedPeersStore.Intent) {
            when (intent) {
                is BlockedPeersStore.Intent.Unblock -> unblock(intent.peer)
                is BlockedPeersStore.Intent.BlockAgain -> scope.launch {
                    if (!blocks.block(intent.peer)) publish(BlockedPeersStore.Label.NotSaved)
                }
            }
        }

        private fun unblock(id: PeerId) {
            if (pause?.isActive == true) return
            val peer = state().blocked?.firstOrNull { it.peer.id == id }?.peer ?: return
            pause = scope.launch { delay(UNBLOCK_PAUSE_MS) }
            scope.launch {
                publish(if (blocks.unblock(id)) BlockedPeersStore.Label.Unblocked(peer) else BlockedPeersStore.Label.NotSaved)
            }
        }
    }

    private object ReducerImpl : Reducer<BlockedPeersStore.State, BlockedPeersStore.Msg> {
        override fun BlockedPeersStore.State.reduce(msg: BlockedPeersStore.Msg): BlockedPeersStore.State =
            when (msg) {
                is BlockedPeersStore.Msg.Loaded -> copy(blocked = msg.blocked)
            }
    }
}

/** Two taps in a row are over by then, and somebody who goes down the list does not wait for it. */
private const val UNBLOCK_PAUSE_MS = 500L
