package com.yet1other.bit.feature.tab.settings.page.backgrounds.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.settings.AppearanceRepository
import com.yet1other.bit.feature.tab.settings.page.backgrounds.store.ChatBackgroundsStore.Intent
import com.yet1other.bit.feature.tab.settings.page.backgrounds.store.ChatBackgroundsStore.Msg
import com.yet1other.bit.feature.tab.settings.page.backgrounds.store.ChatBackgroundsStore.State
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The background in use follows the stored setting; Set writes it. */
@Inject
internal class ChatBackgroundsStoreFactory(
    private val storeFactory: StoreFactory,
    private val appearance: AppearanceRepository,
) {
    fun create(): ChatBackgroundsStore =
        object : ChatBackgroundsStore, Store<Intent, State, Nothing> by storeFactory.create(
            name = "ChatBackgroundsStore",
            initialState = State(),
            bootstrapper = SimpleBootstrapper(ChatBackgroundsStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl : CoroutineExecutor<Intent, ChatBackgroundsStore.Action, State, Msg, Nothing>() {

        override fun executeAction(action: ChatBackgroundsStore.Action) {
            when (action) {
                ChatBackgroundsStore.Action.Observe -> scope.launch {
                    appearance.appearance.map { it.chatBackground }.distinctUntilChanged()
                        .collect { dispatch(Msg.Loaded(it)) }
                }
            }
        }

        override fun executeIntent(intent: Intent) {
            when (intent) {
                is Intent.Set -> scope.launch { appearance.setChatBackground(intent.background) }
            }
        }
    }

    private object ReducerImpl : Reducer<State, Msg> {
        override fun State.reduce(msg: Msg): State =
            when (msg) {
                is Msg.Loaded -> copy(current = msg.background)
            }
    }
}
