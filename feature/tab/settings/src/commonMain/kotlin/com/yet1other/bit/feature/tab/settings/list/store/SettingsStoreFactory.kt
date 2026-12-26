package com.yet1other.bit.feature.tab.settings.list.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.device.NotificationAccess
import com.yet1other.bit.domain.device.NotificationPermission
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.settings.NotificationSettingsRepository
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.domain.storage.storing
import com.yet1other.bit.domain.verify.VerificationRepository
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

@Inject
internal class SettingsStoreFactory(
    private val storeFactory: StoreFactory,
    private val identity: IdentityRepository,
    private val settings: SettingsRepository,
    private val notifications: NotificationSettingsRepository,
    private val access: NotificationAccess,
    private val blocks: BlockRepository,
    private val verification: VerificationRepository,
) {
    fun create(): SettingsStore =
        object : SettingsStore, Store<SettingsStore.Intent, SettingsStore.State, SettingsStore.Label> by storeFactory.create(
            name = "SettingsStore",
            initialState = SettingsStore.State(),
            bootstrapper = SimpleBootstrapper(SettingsStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl :
        CoroutineExecutor<SettingsStore.Intent, SettingsStore.Action, SettingsStore.State, SettingsStore.Msg, SettingsStore.Label>() {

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
                    scope.launch { settings.backgroundMesh.collect { dispatch(SettingsStore.Msg.BackgroundMeshLoaded(it)) } }
                    scope.launch { blocks.blocked.collect { dispatch(SettingsStore.Msg.BlockedLoaded(it.size)) } }
                    scope.launch { verification.verified.collect { dispatch(SettingsStore.Msg.VerifiedLoaded(it.count { one -> !one.peer.blocked })) } }
                    scope.launch {
                        access.permission.collect {
                            dispatch(SettingsStore.Msg.NotificationPermissionRead(it == NotificationPermission.Granted))
                        }
                    }
                    scope.launch {
                        notifications.messages.collect { dispatch(SettingsStore.Msg.NotifyMessagesLoaded(it)) }
                    }
                    scope.launch {
                        notifications.textOnLockScreen.collect { dispatch(SettingsStore.Msg.TextOnLockScreenLoaded(it)) }
                    }
                }
            }
        }

        override fun executeIntent(intent: SettingsStore.Intent) {
            when (intent) {
                SettingsStore.Intent.ToggleFingerprint -> dispatch(SettingsStore.Msg.FingerprintToggled)
                is SettingsStore.Intent.SetAvatar -> setAvatar(intent.avatar)
            }
        }

        /** The card follows identity.state. The avatar in use is not written again, so a default that was never changed stays one. */
        private fun setAvatar(avatar: Avatar) {
            if (avatar == state().identity?.avatar) return
            save { if (!identity.setAvatar(avatar)) publish(SettingsStore.Label.NotSaved) }
        }

        /** The state follows the stored value, so a write that failed leaves the old one there. */
        private fun save(write: suspend () -> Unit) {
            scope.launch { storing(onNotStored = { publish(SettingsStore.Label.NotSaved) }) { write() } }
        }
    }

    private object ReducerImpl : Reducer<SettingsStore.State, SettingsStore.Msg> {
        override fun SettingsStore.State.reduce(msg: SettingsStore.Msg): SettingsStore.State =
            when (msg) {
                is SettingsStore.Msg.IdentityLoaded -> copy(identity = msg.identity)
                is SettingsStore.Msg.ThemeLoaded -> copy(theme = msg.theme)
                is SettingsStore.Msg.ReadReceiptsLoaded -> copy(readReceipts = msg.on)
                is SettingsStore.Msg.LiveHistoryLoaded -> copy(liveHistory = msg.history)
                is SettingsStore.Msg.NotificationPermissionRead -> copy(notificationsAllowed = msg.allowed)
                is SettingsStore.Msg.NotifyMessagesLoaded -> copy(notifyMessages = msg.on)
                is SettingsStore.Msg.TextOnLockScreenLoaded -> copy(textOnLockScreen = msg.on)
                is SettingsStore.Msg.BackgroundMeshLoaded -> copy(backgroundMesh = msg.on)
                is SettingsStore.Msg.BlockedLoaded -> copy(blocked = msg.count)
                is SettingsStore.Msg.VerifiedLoaded -> copy(verified = msg.count)
                SettingsStore.Msg.FingerprintToggled -> copy(fingerprintOpen = !fingerprintOpen)
            }
    }
}
