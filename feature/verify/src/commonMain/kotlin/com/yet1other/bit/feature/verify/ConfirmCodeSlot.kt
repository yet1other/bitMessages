package com.yet1other.bit.feature.verify

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.slot.SlotNavigation
import com.arkivanov.decompose.router.slot.activate
import com.arkivanov.decompose.router.slot.childSlot
import com.arkivanov.decompose.router.slot.dismiss
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.lifecycle.subscribe
import com.yet1other.bit.common.decompose.coroutineScope
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.domain.verify.VerifyRequest
import com.yet1other.bit.feature.verify.ConfirmCodeComponent.Output
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The dialog slot of a screen that shows your code: it asks one question after the other, each in a component of its own, while the screen
 * is started. The next one waits until the answer to the one on screen is stored, and an answered one never opens again. Never saved: a
 * question is over long before a new process could ask it.
 */
fun <D : Any> ComponentContext.confirmCodeSlot(
    key: String,
    verification: VerificationRepository,
    confirmCode: ConfirmCodeComponent.Factory,
    dialog: (ConfirmCodeComponent) -> D,
    onAnswered: (Output.Answered) -> Unit,
): Value<ChildSlot<*, D>> {
    val questions = Questions(confirmCode, dialog, onAnswered)
    val slot = childSlot(source = questions.navigation, serializer = null, key = key, childFactory = questions::open)
    val scope = coroutineScope()
    var following: Job? = null
    lifecycle.subscribe(
        onStart = { following = scope.launch { verification.request.collect(questions::onRequest) } },
        onStop = { following?.cancel() },
    )
    return slot
}

private class Questions<D : Any>(
    private val confirmCode: ConfirmCodeComponent.Factory,
    private val dialog: (ConfirmCodeComponent) -> D,
    private val onAnswered: (Output.Answered) -> Unit,
) {
    val navigation = SlotNavigation<Question>()

    /** The one on screen. */
    private var current: Pair<Long, ConfirmCodeComponent>? = null

    /** What came while an answer was being stored. */
    private var next: VerifyRequest? = null

    /** Its request can come once more before it goes: storing the mark changes the person in it. */
    private var answered: Long? = null

    fun open(question: Question, context: ComponentContext): D {
        val component = confirmCode(context, question.request) { onOutput(question.request.id, it) }
        current = question.request.id to component
        return dialog(component)
    }

    fun onRequest(request: VerifyRequest?) {
        next = request?.takeIf { it.id != answered }
        ask()
    }

    private fun ask() {
        if (current?.second?.model?.value?.answering != true) next?.let { navigation.activate(Question(it)) }
    }

    private fun onOutput(id: Long, output: Output) {
        if (next?.id == id) next = null
        current = null
        navigation.dismiss()
        if (output is Output.Answered) {
            answered = id
            onAnswered(output)
            ask()
        }
    }
}

/** One question is one dialog, also when a name arrives and the request comes again. */
private class Question(val request: VerifyRequest) {
    override fun equals(other: Any?): Boolean = other is Question && other.request.id == request.id

    override fun hashCode(): Int = request.id.hashCode()
}
