package com.yet1other.bit.messaging.verify

import com.yet1other.bit.common.state.Next
import com.yet1other.bit.common.state.Reducer
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.messaging.inner.InnerPayload.OneTimeValue
import com.yet1other.bit.transport.PeerId

/** What became of the one use of a value. */
internal enum class Use { Waiting, Confirmed, Different, Over }

/** A value this phone showed. Before [until] a peer may name it; once used, [peer] gets the same answer again until then. */
internal data class ShownValue(val value: OneTimeValue, val until: Long, val peer: PeerId? = null, val use: Use? = null)

/** [peer] scanned our code and the user has not answered. [fingerprint]: the whole one, of the keys of its session then. */
internal data class Asked(val id: Long, val peer: PeerId, val value: OneTimeValue, val fingerprint: ByteArray, val until: Long, val storing: Boolean = false)

/** This phone scanned the code of [peer] and waits for its user. */
internal data class Scan(val id: Long, val peer: PeerId, val value: OneTimeValue, val until: Long)

/** What one neighbor used of its share since [since]. */
internal data class Spent(val since: Long, val questions: Int = 0, val answers: Int = 0)

internal data class VerifyState(
    /** How many screens show the code. */
    val screens: Int = 0,
    val current: OneTimeValue? = null,
    val shown: List<ShownValue> = emptyList(),
    val asked: List<Asked> = emptyList(),
    val scan: Scan? = null,
    val spent: Map<PeerId, Spent> = emptyMap(),
    val nextId: Long = 1,
    /** Requests over a neighbor's share: the user was not asked and nothing was answered. */
    val limited: Long = 0,
)

internal sealed interface VerifyEvent {
    data object ScreenOn : VerifyEvent
    data object ScreenOff : VerifyEvent
    data class NewValue(val value: OneTimeValue, val now: Long) : VerifyEvent
    class Request(val from: PeerId, val value: OneTimeValue, val fingerprint: ByteArray, val now: Long) : VerifyEvent

    /** [reply] is told at once when there is nothing to answer, else by the store. */
    class Answer(val id: Long, val match: Boolean, val now: Long, val reply: (Boolean) -> Unit) : VerifyEvent
    data class Stored(val id: Long, val match: Boolean, val ok: Boolean, val now: Long) : VerifyEvent
    data class ScanBegins(val id: Long, val peer: PeerId, val value: OneTimeValue, val now: Long) : VerifyEvent
    data class ScanLeft(val id: Long) : VerifyEvent
    data class Reply(val from: PeerId, val value: OneTimeValue, val result: ScanResult) : VerifyEvent
    data class Blocked(val peer: PeerId) : VerifyEvent

    /** The mesh stopped, with every session. */
    data object MeshOff : VerifyEvent
    data class Fired(val timer: VerifyTimer, val now: Long) : VerifyEvent
}

/** How a [Scan] ended. */
internal enum class ScanResult { Confirmed, Different, TooOld, NoAnswer, NotNear, Blocked }

internal sealed interface VerifyTimer {
    data object Rotate : VerifyTimer
    data class AskedOver(val id: Long) : VerifyTimer
    data class ScanAgain(val id: Long) : VerifyTimer
    data class ScanOver(val id: Long) : VerifyTimer
}

internal sealed interface VerifyEffect {
    /** Draw a value: it comes back as [VerifyEvent.NewValue]. */
    data object Draw : VerifyEffect
    data class Send(val to: PeerId, val payload: InnerPayload) : VerifyEffect
    class Store(val asked: Asked, val match: Boolean, val reply: (Boolean) -> Unit) : VerifyEffect
    class Refuse(val reply: (Boolean) -> Unit) : VerifyEffect
    data class ScanEnds(val id: Long, val result: ScanResult) : VerifyEffect
    data class Start(val timer: VerifyTimer, val atMs: Long) : VerifyEffect
    data class Cancel(val timer: VerifyTimer) : VerifyEffect
}

private typealias Step = Next<VerifyState, VerifyEffect>

/**
 * Both sides of ADR-013. The phone that shows: a value may be named for [VALUE_MS] and only while a screen shows the code, the first peer that names it is
 * the one the user is asked about, and the screen gets a new one at once. The phone that scans: one scan at a time; it repeats its request until it is
 * answered, and a repeated request gets the same answer, so a lost packet of either side heals. Every peer here is at the other end of its proven link.
 */
internal object VerifyReducer : Reducer<VerifyState, VerifyEvent, VerifyEffect> {
    /** How long a value may be named, and how long either user is waited for. */
    const val VALUE_MS = 60_000L
    const val ROTATE_MS = 30_000L
    const val REQUEST_AGAIN_MS = 3_000L

    /** The share of one neighbor in [SHARE_MS]: questions to the user, and answers sent. An honest scan makes 1 question and at most 20 requests. */
    const val SHARE_MS = 60_000L
    const val MAX_QUESTIONS = 5
    const val MAX_ANSWERS = 30

    /** Questions that wait for the user at the same time, one per neighbor. */
    const val MAX_ASKED = 4

    /** The rotation and every neighbor's questions fit. A value that has to make room is only unknown from then on. */
    const val MAX_SHOWN = 32

    override fun reduce(state: VerifyState, event: VerifyEvent): Step = when (event) {
        VerifyEvent.ScreenOn -> Next(state.copy(screens = state.screens + 1), if (state.screens == 0) listOf(VerifyEffect.Draw) else emptyList())
        VerifyEvent.ScreenOff -> screenOff(state)
        is VerifyEvent.NewValue -> newValue(state, event)
        is VerifyEvent.Request -> request(state.at(event.now), event)
        is VerifyEvent.Answer -> answer(state, event)
        is VerifyEvent.Stored -> stored(state, event)
        is VerifyEvent.ScanBegins -> scanBegins(state, event)
        is VerifyEvent.ScanLeft -> if (state.scan?.id == event.id) Next(state.copy(scan = null), timersOf(event.id)) else Next(state)
        is VerifyEvent.Reply -> if (state.scan?.peer == event.from && state.scan.value == event.value) scanEnds(state, event.result) else Next(state)
        is VerifyEvent.Blocked -> questionsOver(state) { it.peer == event.peer }
            .then { if (it.scan?.peer == event.peer) scanEnds(it, ScanResult.Blocked) else Next(it) }
        VerifyEvent.MeshOff -> questionsOver(state) { true }.then { scanEnds(it, ScanResult.NotNear) }
        is VerifyEvent.Fired -> fired(state.at(event.now), event)
    }

    /** Without what is over at [now]. */
    private fun VerifyState.at(now: Long) = copy(
        shown = shown.filter { now < it.until },
        spent = spent.filterValues { now - it.since < SHARE_MS },
    )

    private fun Step.then(step: (VerifyState) -> Step): Step = step(state).let { Next(it.state, effects + it.effects) }

    // --- the phone that shows ----------------------------------------------------------------------------

    private fun screenOff(state: VerifyState): Step {
        val screens = (state.screens - 1).coerceAtLeast(0)
        if (screens > 0) return Next(state.copy(screens = screens))
        // A question to the user stays: its page may have taken the place of the code.
        return Next(
            state.copy(screens = 0, current = null, shown = state.shown.filter { it.use != null }),
            listOf(VerifyEffect.Cancel(VerifyTimer.Rotate)),
        )
    }

    private fun newValue(state: VerifyState, event: VerifyEvent.NewValue): Step {
        if (state.screens == 0) return Next(state)
        val shown = state.at(event.now).shown + ShownValue(event.value, until = event.now + VALUE_MS)
        return Next(
            state.copy(current = event.value, shown = shown.takeLast(MAX_SHOWN)),
            listOf(VerifyEffect.Start(VerifyTimer.Rotate, event.now + ROTATE_MS)),
        )
    }

    private fun request(state: VerifyState, event: VerifyEvent.Request): Step {
        val shown = state.shown.firstOrNull { it.value == event.value }
        val spent = state.spent[event.from] ?: Spent(event.now)
        fun answered(payload: InnerPayload): Step =
            if (spent.answers >= MAX_ANSWERS) {
                Next(state.copy(limited = state.limited + 1))
            } else {
                Next(
                    state.copy(spent = state.spent + (event.from to spent.copy(answers = spent.answers + 1))),
                    listOf(VerifyEffect.Send(event.from, payload)),
                )
            }

        val unknown = InnerPayload.VerifyReject(event.value, different = false)
        if (shown?.use != null && shown.peer == event.from) {
            return when (shown.use) {
                Use.Waiting -> Next(state)
                Use.Confirmed -> answered(InnerPayload.VerifyConfirm(event.value))
                Use.Different -> answered(InnerPayload.VerifyReject(event.value, different = true))
                Use.Over -> answered(unknown)
            }
        }
        // A phone that shows no code says nothing: else a neighbor could ask whether somebody is about to verify.
        if (state.screens == 0) return Next(state)
        if (shown == null || shown.use != null) return answered(unknown)
        if (spent.questions >= MAX_QUESTIONS || state.asked.count { it.peer != event.from } >= MAX_ASKED) {
            return Next(state.copy(limited = state.limited + 1))
        }
        // The peer scanned again, so nobody waits for the answer to its question of before.
        return questionsOver(state) { it.peer == event.from }.then { now ->
            val asked = Asked(now.nextId, event.from, event.value, event.fingerprint, until = event.now + VALUE_MS)
            Next(
                now.copy(
                    asked = now.asked + asked,
                    shown = now.shown.map { if (it === shown) it.copy(until = asked.until, peer = event.from, use = Use.Waiting) else it },
                    current = now.current.takeIf { it != event.value },
                    spent = now.spent + (event.from to spent.copy(questions = spent.questions + 1)),
                    nextId = now.nextId + 1,
                ),
                listOf(VerifyEffect.Start(VerifyTimer.AskedOver(asked.id), asked.until), VerifyEffect.Draw),
            )
        }
    }

    private fun VerifyState.used(value: OneTimeValue, use: Use) = copy(shown = shown.map { if (it.value == value) it.copy(use = use) else it })

    /** Nobody can answer these any more. An answer that is being stored is stored all the same, but the peer does not hear of it. */
    private fun questionsOver(state: VerifyState, which: (Asked) -> Boolean): Step =
        state.asked.filter(which).fold<Asked, Step>(Next(state)) { next, asked ->
            next.then {
                Next(it.copy(asked = it.asked - asked).used(asked.value, Use.Over), listOf(VerifyEffect.Cancel(VerifyTimer.AskedOver(asked.id))))
            }
        }

    private fun answer(state: VerifyState, event: VerifyEvent.Answer): Step {
        val asked = state.asked.firstOrNull { it.id == event.id && !it.storing && event.now < it.until }
            ?: return Next(state, listOf(VerifyEffect.Refuse(event.reply)))
        return Next(
            state.copy(asked = state.asked.map { if (it.id == event.id) it.copy(storing = true) else it }),
            listOf(VerifyEffect.Store(asked, event.match, event.reply)),
        )
    }

    /** The peer hears of it only once it is stored. Not stored: the user can answer again. */
    private fun stored(state: VerifyState, event: VerifyEvent.Stored): Step {
        val asked = state.asked.firstOrNull { it.id == event.id } ?: return Next(state)
        if (!event.ok && event.now >= asked.until) return questionsOver(state) { it.id == event.id }
        if (!event.ok) return Next(state.copy(asked = state.asked.map { if (it.id == event.id) it.copy(storing = false) else it }))
        val payload = if (event.match) InnerPayload.VerifyConfirm(asked.value) else InnerPayload.VerifyReject(asked.value, different = true)
        return Next(
            state.copy(asked = state.asked - asked).used(asked.value, if (event.match) Use.Confirmed else Use.Different),
            listOf(VerifyEffect.Cancel(VerifyTimer.AskedOver(asked.id)), VerifyEffect.Send(asked.peer, payload)),
        )
    }

    // --- the phone that scans ----------------------------------------------------------------------------

    private fun scanBegins(state: VerifyState, event: VerifyEvent.ScanBegins): Step = scanEnds(state, ScanResult.NoAnswer).then {
        val until = event.now + VALUE_MS
        Next(
            it.copy(scan = Scan(event.id, event.peer, event.value, until)),
            listOf(
                VerifyEffect.Send(event.peer, InnerPayload.VerifyRequest(event.value)),
                VerifyEffect.Start(VerifyTimer.ScanAgain(event.id), event.now + REQUEST_AGAIN_MS),
                VerifyEffect.Start(VerifyTimer.ScanOver(event.id), until),
            ),
        )
    }

    private fun scanEnds(state: VerifyState, result: ScanResult): Step {
        val scan = state.scan ?: return Next(state)
        return Next(state.copy(scan = null), timersOf(scan.id) + VerifyEffect.ScanEnds(scan.id, result))
    }

    private fun timersOf(scan: Long): List<VerifyEffect> =
        listOf(VerifyEffect.Cancel(VerifyTimer.ScanAgain(scan)), VerifyEffect.Cancel(VerifyTimer.ScanOver(scan)))

    private fun fired(state: VerifyState, event: VerifyEvent.Fired): Step = when (val timer = event.timer) {
        VerifyTimer.Rotate -> Next(state, if (state.screens > 0) listOf(VerifyEffect.Draw) else emptyList())
        // An answer on its way to the database came in time; [stored] ends the question.
        is VerifyTimer.AskedOver -> questionsOver(state) { it.id == timer.id && !it.storing }
        is VerifyTimer.ScanOver -> if (state.scan?.id == timer.id) scanEnds(state, ScanResult.NoAnswer) else Next(state)
        is VerifyTimer.ScanAgain -> state.scan?.takeIf { it.id == timer.id }?.let {
            Next(
                state,
                listOf(VerifyEffect.Send(it.peer, InnerPayload.VerifyRequest(it.value)), VerifyEffect.Start(timer, event.now + REQUEST_AGAIN_MS)),
            )
        } ?: Next(state)
    }
}
