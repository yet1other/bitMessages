package com.yet1other.bit.feature.tab.settings.dialog.qr.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.device.AppPresence
import com.yet1other.bit.domain.verify.VerificationRepository
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** A phone that shows no code cannot be asked anything, so it is collected only while somebody can see it. */
@Inject
internal class MyQrCodeStoreFactory(
    private val storeFactory: StoreFactory,
    private val verification: VerificationRepository,
    private val presence: AppPresence,
) {
    fun create(): MyQrCodeStore =
        object : MyQrCodeStore, Store<MyQrCodeStore.Intent, MyQrCodeStore.State, Nothing> by storeFactory.create(
            name = "MyQrCodeStore",
            initialState = MyQrCodeStore.State(),
            bootstrapper = SimpleBootstrapper(MyQrCodeStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl :
        CoroutineExecutor<MyQrCodeStore.Intent, MyQrCodeStore.Action, MyQrCodeStore.State, MyQrCodeStore.Msg, Nothing>() {

        private var showing: Job? = null
        private val started = MutableStateFlow(false)

        override fun executeAction(action: MyQrCodeStore.Action) {
            when (action) {
                MyQrCodeStore.Action.Observe -> show()
            }
        }

        override fun executeIntent(intent: MyQrCodeStore.Intent) {
            when (intent) {
                MyQrCodeStore.Intent.ShowCode -> {
                    dispatch(MyQrCodeStore.Msg.OutcomeChanged(null))
                    show()
                }
                is MyQrCodeStore.Intent.Started -> started.value = intent.started
                is MyQrCodeStore.Intent.OutcomeChanged -> {
                    showing?.cancel()
                    dispatch(MyQrCodeStore.Msg.OutcomeChanged(intent.outcome))
                }
            }
        }

        private fun show() {
            showing?.cancel()
            showing = scope.launch {
                combine(presence.onScreen, started) { app, page -> app && page }.distinctUntilChanged().collectLatest { seen ->
                    if (seen) {
                        verification.myCode.collect { dispatch(MyQrCodeStore.Msg.CodeChanged(it)) }
                    } else {
                        dispatch(MyQrCodeStore.Msg.CodeChanged(null))
                    }
                }
            }
        }
    }

    private object ReducerImpl : Reducer<MyQrCodeStore.State, MyQrCodeStore.Msg> {
        override fun MyQrCodeStore.State.reduce(msg: MyQrCodeStore.Msg): MyQrCodeStore.State =
            when (msg) {
                is MyQrCodeStore.Msg.CodeChanged -> copy(code = msg.code)
                // An old code never shows again.
                is MyQrCodeStore.Msg.OutcomeChanged -> copy(code = null, outcome = msg.outcome)
            }
    }
}
