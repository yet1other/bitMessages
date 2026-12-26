package com.yet1other.bit.feature.tab.settings.page.privacy.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.storage.storing
import com.yet1other.bit.domain.verify.VerificationRepository
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

/** A toggle writes the setting; the state follows the stored value, so it never shows a choice that was not saved. */
@Inject
internal class PrivacyStoreFactory(
    private val storeFactory: StoreFactory,
    private val settings: SettingsRepository,
    private val saved: SavedMessagesRepository,
    private val blocks: BlockRepository,
    private val verification: VerificationRepository,
) {
    fun create(): PrivacyStore =
        object : PrivacyStore, Store<PrivacyStore.Intent, PrivacyStore.State, PrivacyStore.Label> by storeFactory.create(
            name = "PrivacyStore",
            initialState = PrivacyStore.State(),
            bootstrapper = SimpleBootstrapper(PrivacyStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl :
        CoroutineExecutor<PrivacyStore.Intent, PrivacyStore.Action, PrivacyStore.State, PrivacyStore.Msg, PrivacyStore.Label>() {

        override fun executeAction(action: PrivacyStore.Action) {
            when (action) {
                PrivacyStore.Action.Observe -> {
                    scope.launch { settings.readReceipts.collect { dispatch(PrivacyStore.Msg.ReadReceiptsLoaded(it)) } }
                    scope.launch {
                        settings.typingIndicator.collect { dispatch(PrivacyStore.Msg.TypingIndicatorLoaded(it)) }
                    }
                    scope.launch { saved.eraseOnWipe.collect { dispatch(PrivacyStore.Msg.EraseSavedLoaded(it)) } }
                    scope.launch { blocks.blocked.collect { dispatch(PrivacyStore.Msg.BlockedLoaded(it.size)) } }
                    scope.launch { verification.verified.collect { dispatch(PrivacyStore.Msg.VerifiedLoaded(it.count { one -> !one.peer.blocked })) } }
                }
            }
        }

        override fun executeIntent(intent: PrivacyStore.Intent) {
            val state = state()
            when (intent) {
                PrivacyStore.Intent.ToggleReadReceipts -> save { settings.setReadReceipts(!state.readReceipts) }
                PrivacyStore.Intent.ToggleTypingIndicator -> save { settings.setTypingIndicator(!state.typingIndicator) }
                PrivacyStore.Intent.ToggleEraseSaved -> save { saved.setEraseOnWipe(!state.eraseSaved) }
            }
        }

        /** The state follows the stored value, so a write that failed leaves the old one there. */
        private fun save(write: suspend () -> Unit) {
            scope.launch { storing(onNotStored = { publish(PrivacyStore.Label.NotSaved) }) { write() } }
        }
    }

    private object ReducerImpl : Reducer<PrivacyStore.State, PrivacyStore.Msg> {
        override fun PrivacyStore.State.reduce(msg: PrivacyStore.Msg): PrivacyStore.State =
            when (msg) {
                is PrivacyStore.Msg.ReadReceiptsLoaded -> copy(readReceipts = msg.on)
                is PrivacyStore.Msg.TypingIndicatorLoaded -> copy(typingIndicator = msg.on)
                is PrivacyStore.Msg.EraseSavedLoaded -> copy(eraseSaved = msg.on)
                is PrivacyStore.Msg.BlockedLoaded -> copy(blocked = msg.count)
                is PrivacyStore.Msg.VerifiedLoaded -> copy(verified = msg.count)
            }
    }
}
