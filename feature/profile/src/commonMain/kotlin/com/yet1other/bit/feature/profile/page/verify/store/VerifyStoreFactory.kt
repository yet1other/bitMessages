package com.yet1other.bit.feature.profile.page.verify.store

import com.arkivanov.mvikotlin.core.store.Reducer
import com.arkivanov.mvikotlin.core.store.SimpleBootstrapper
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.CoroutineExecutor
import com.yet1other.bit.domain.device.AppPresence
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerRepository
import com.yet1other.bit.domain.verify.ScanStep
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.CameraAccess
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyResult
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStore.Intent
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStore.Label
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStore.Msg
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStore.State
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStore.Step
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Inject
internal class VerifyStoreFactory(
    private val storeFactory: StoreFactory,
    private val peers: PeerRepository,
    private val verification: VerificationRepository,
    private val presence: AppPresence,
) {
    fun create(peer: PeerId): VerifyStore =
        object : VerifyStore, Store<Intent, State, Label> by storeFactory.create(
            name = "VerifyStore",
            initialState = State(peer),
            bootstrapper = SimpleBootstrapper(VerifyStore.Action.Observe),
            executorFactory = ::ExecutorImpl,
            reducer = ReducerImpl,
        ) {}

    private inner class ExecutorImpl : CoroutineExecutor<Intent, VerifyStore.Action, State, Msg, Label>() {

        /** What the step on screen needs: the wait, the own code, the safety number. It ends with the step, so a late answer changes nothing. */
        private var work: Job? = null

        private val started = MutableStateFlow(false)

        /** Being stored: a second tap adds nothing. */
        private var confirming = false

        override fun executeAction(action: VerifyStore.Action) {
            when (action) {
                VerifyStore.Action.Observe -> scope.launch {
                    peers.peer(state().id).collect { peer ->
                        dispatch(Msg.PeerLoaded(peer))
                        // From another pane, or while the page was behind the app.
                        if (peer.blocked && state().step !is Step.Result) goTo(Step.Result(VerifyResult.Blocked))
                    }
                }
            }
        }

        override fun executeIntent(intent: Intent) {
            when (intent) {
                Intent.Scan -> if (state().camera == CameraAccess.Missing) showMyCode() else goTo(Step.Scan)
                Intent.ShowMyCode -> showMyCode()
                Intent.Compare -> goTo(Step.Compare()) {
                    verification.safetyNumber(state().id).collect { dispatch(Msg.StepChanged(Step.Compare(loaded = true, number = it))) }
                }
                is Intent.CameraChanged -> {
                    dispatch(Msg.CameraKnown(intent.access))
                    if (intent.access == CameraAccess.Missing && state().step == Step.Scan) showMyCode()
                }
                is Intent.CodeScanned -> if (state().step == Step.Scan) scan(intent.text)
                Intent.NumbersMatch -> confirm()
                Intent.NumbersDiffer -> if (state().step is Step.Compare) goTo(Step.Result(VerifyResult.Mismatch))
                is Intent.Answered -> goTo(Step.Result(intent.result, about = intent.peer, markStays = intent.markStays))
                is Intent.Started -> started.value = intent.started
            }
        }

        /** Only while somebody can see it: a phone that shows no code cannot be asked anything. */
        private fun showMyCode() = goTo(Step.MyCode) {
            combine(presence.onScreen, started) { app, page -> app && page }.distinctUntilChanged().collectLatest { seen ->
                if (seen) verification.myCode.collect { dispatch(Msg.MyCodeChanged(it)) } else dispatch(Msg.MyCodeChanged(null))
            }
        }

        private fun scan(text: String) = goTo(Step.Waiting()) {
            verification.scan(text, expected = state().id).collect { now ->
                when (now) {
                    is ScanStep.Waiting -> dispatch(Msg.StepChanged(Step.Waiting(now.checkCode)))
                    is ScanStep.Over -> dispatch(Msg.StepChanged(now.toResult()))
                }
            }
        }

        private fun confirm() {
            if (confirming || (state().step as? Step.Compare)?.number == null) return
            confirming = true
            scope.launch {
                val stored = verification.confirmSafetyNumber(state().id)
                confirming = false
                when {
                    !stored -> publish(Label.NotSaved)
                    state().step is Step.Compare -> goTo(Step.Result(VerifyResult.YouVerified))
                }
            }
        }

        private fun goTo(step: Step, block: (suspend () -> Unit)? = null) {
            work?.cancel()
            dispatch(Msg.StepChanged(step))
            work = block?.let { scope.launch { it() } }
        }
    }

    private object ReducerImpl : Reducer<State, Msg> {
        override fun State.reduce(msg: Msg): State =
            when (msg) {
                is Msg.PeerLoaded -> copy(peer = msg.peer)
                is Msg.CameraKnown -> copy(camera = msg.access)
                // An old code never shows again.
                is Msg.StepChanged -> copy(step = msg.step, myCode = null)
                is Msg.MyCodeChanged -> copy(myCode = msg.code)
            }
    }
}

private fun ScanStep.Over.toResult(): Step.Result = when (this) {
    is ScanStep.Verified -> Step.Result(VerifyResult.VerifiedEachOther)
    is ScanStep.SawDifferentCode -> Step.Result(VerifyResult.TheySawDifferentCode)
    is ScanStep.OtherPerson -> Step.Result(VerifyResult.OtherPerson, other = peer)
    ScanStep.Failed.NotACode -> Step.Result(VerifyResult.NotACode)
    ScanStep.Failed.Yours -> Step.Result(VerifyResult.Yours)
    ScanStep.Failed.NotNear -> Step.Result(VerifyResult.NotNear)
    ScanStep.Failed.TooOld -> Step.Result(VerifyResult.TooOld)
    ScanStep.Failed.NoAnswer -> Step.Result(VerifyResult.NoAnswer)
    ScanStep.Failed.NotStored -> Step.Result(VerifyResult.NotStored)
    ScanStep.Failed.Blocked -> Step.Result(VerifyResult.Blocked)
}
