package com.yet1other.bit.feature.profile.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.peer.BlockRepository
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

@Inject
internal class ProfileStoreFactory(
    private val storeFactory: StoreFactory,
    private val chats: ChatRepository,
    private val blocks: BlockRepository,
) {
    fun create(chat: ChatId): ProfileStore =
        object : ProfileStore, Store<ProfileStore.Intent, ProfileStore.State, ProfileStore.Label> by storeFactory.create(
            name = "ProfileStore",
            initialState = ProfileStore.State(),
            bootstrapper = SimpleBootstrapper(ProfileStore.Action.Observe),
            executorFactory = { ExecutorImpl(chat) },
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl(private val chat: ChatId) :
        CoroutineExecutor<ProfileStore.Intent, ProfileStore.Action, ProfileStore.State, ProfileStore.Msg, ProfileStore.Label>() {

        override fun executeAction(action: ProfileStore.Action) {
            when (action) {
                ProfileStore.Action.Observe -> scope.launch {
                    chats.chat(chat).collect { dispatch(ProfileStore.Msg.HeaderLoaded(it)) }
                }
            }
        }

        override fun executeIntent(intent: ProfileStore.Intent) {
            when (intent) {
                ProfileStore.Intent.Unblock -> {
                    val peer = state().header?.peer?.takeIf { it.blocked } ?: return
                    scope.launch { if (!blocks.unblock(peer.id)) publish(ProfileStore.Label.NotSaved) }
                }
            }
        }
    }

    private object ReducerImpl : Reducer<ProfileStore.State, ProfileStore.Msg> {
        override fun ProfileStore.State.reduce(msg: ProfileStore.Msg): ProfileStore.State =
            when (msg) {
                is ProfileStore.Msg.HeaderLoaded -> copy(header = msg.header)
            }
    }
}
