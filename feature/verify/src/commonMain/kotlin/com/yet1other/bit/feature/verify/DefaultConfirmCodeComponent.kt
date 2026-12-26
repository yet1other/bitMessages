package com.yet1other.bit.feature.verify

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.domain.verify.VerifyRequest
import com.yet1other.bit.feature.verify.ConfirmCodeComponent.Output
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch

/** Follows the request while it is open: a name can still arrive, and the question goes when the request does. */
internal class DefaultConfirmCodeComponent(
    componentContext: ComponentContext,
    private val verification: VerificationRepository,
    private var request: VerifyRequest,
    private val onOutput: (Output) -> Unit,
) : ConfirmCodeComponent, ComponentContext by componentContext {

    private val state = MutableValue(request.toModel(answering = false))
    override val model: Value<ConfirmCodeComponent.Model> = state

    private val scope = coroutineScope()

    init {
        scope.launch {
            verification.request.collect { now ->
                when {
                    now?.id == request.id -> {
                        request = now
                        state.value = now.toModel(state.value.answering)
                    }
                    // The answer itself ends the request; [answer] tells how.
                    !state.value.answering -> onOutput(Output.Gone)
                }
            }
        }
    }

    override fun onMatchClicked() = answer(match = true)

    override fun onDifferentClicked() = answer(match = false)

    private fun answer(match: Boolean) {
        if (state.value.answering) return
        state.value = state.value.copy(answering = true)
        scope.launch {
            val taken = verification.answer(request, match)
            onOutput(
                when {
                    !taken -> Output.TooLate(request.peer)
                    match -> Output.Matched(request.peer)
                    else -> Output.Different(request.peer)
                },
            )
        }
    }

    private fun VerifyRequest.toModel(answering: Boolean) = ConfirmCodeComponent.Model(
        peer = PersonToVerify(peer.name, peer.avatar, fingerprint.take(2)),
        checkCode = checkCode.groups,
        answering = answering,
    )
}

@Inject
internal class DefaultConfirmCodeComponentFactory(private val verification: VerificationRepository) : ConfirmCodeComponent.Factory {
    override fun invoke(componentContext: ComponentContext, request: VerifyRequest, onOutput: (Output) -> Unit): ConfirmCodeComponent =
        DefaultConfirmCodeComponent(componentContext, verification, request, onOutput)
}
