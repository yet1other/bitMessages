package com.yet1other.bit.messaging.verify

import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.messaging.inner.InnerPayload.OneTimeValue
import com.yet1other.bit.transport.PeerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules of ADR-013 without a radio: one use, one minute, only while a code is shown, one neighbor cannot flood. */
class VerifyReducerTest {
    private val ann = PeerId(1)
    private val ben = PeerId(2)
    private var state = VerifyState()
    private var drawn = 0

    private fun value(n: Int) = OneTimeValue(ByteArray(16) { n.toByte() })

    /** Runs [event]; a drawn value comes back at once, as in the app. Gives what else came out. */
    private fun on(event: VerifyEvent, now: Long = 0): List<VerifyEffect> {
        val next = VerifyReducer.reduce(state, event)
        state = next.state
        return next.effects.flatMap { if (it == VerifyEffect.Draw) on(VerifyEvent.NewValue(value(++drawn), now), now) else listOf(it) }
    }

    private fun ask(from: PeerId, value: OneTimeValue, now: Long = 0) = on(VerifyEvent.Request(from, value, ByteArray(32), now), now)
    private fun answer(id: Long, match: Boolean, now: Long = 0, ok: Boolean = true): Boolean {
        var refused = false
        val store = on(VerifyEvent.Answer(id, match, now) { refused = !it }).filterIsInstance<VerifyEffect.Refuse>().onEach { it.reply(false) }
        if (store.isNotEmpty()) return !refused
        on(VerifyEvent.Stored(id, match, ok, now))
        return ok
    }

    private fun List<VerifyEffect>.sent() = filterIsInstance<VerifyEffect.Send>().map { it.to to it.payload }
    private fun unknown(value: OneTimeValue) = InnerPayload.VerifyReject(value, different = false)
    private fun rotate(now: Long) = on(VerifyEvent.Fired(VerifyTimer.Rotate, now), now)
    private val asked get() = state.asked.single()

    @Test
    fun theFirstScannerIsAskedAboutAndTheNextOneNeedsTheNewCode() {
        on(VerifyEvent.ScreenOn)
        val code = state.current!!
        assertEquals(emptyList(), ask(ann, code).sent())
        assertEquals(ann, asked.peer)
        assertEquals(value(2), state.current, "a new code at once")
        assertEquals(listOf(ben to unknown(code)), ask(ben, code).sent())
        assertEquals(1, state.asked.size)
        ask(ben, state.current!!)
        assertEquals(listOf(ann, ben), state.asked.map { it.peer })
    }

    @Test
    fun aRepeatedRequestGetsTheSameAnswerAlsoWithTheCodeClosed() {
        on(VerifyEvent.ScreenOn)
        val code = state.current!!
        ask(ann, code)
        assertEquals(emptyList(), ask(ann, code), "still waiting for the user")
        on(VerifyEvent.ScreenOff)
        assertNotNull(state.asked.singleOrNull(), "the question took the place of the code")
        assertTrue(answer(asked.id, match = true, now = 20_000))
        assertEquals(listOf(ann to InnerPayload.VerifyConfirm(code)), ask(ann, code, 23_000).sent())
        assertEquals(emptyList(), ask(ben, code, 23_000).sent(), "somebody else hears nothing")
        assertEquals(emptyList(), ask(ann, code, 60_000).sent(), "after a minute it is forgotten")
    }

    @Test
    fun aDifferentCodeIsSaidAndStaysSaid() {
        on(VerifyEvent.ScreenOn)
        val code = state.current!!
        ask(ann, code)
        answer(asked.id, match = false)
        assertEquals(emptyList(), state.asked)
        assertEquals(listOf(ann to InnerPayload.VerifyReject(code, different = true)), ask(ann, code, 5).sent())
    }

    @Test
    fun aValueLivesAMinuteAndTheOneBeforeTheLastStillWorks() {
        on(VerifyEvent.ScreenOn)
        val first = state.current!!
        rotate(30_000)
        assertEquals(value(2), state.current)
        assertEquals(listOf(ann to unknown(first)), ask(ann, first, 60_000).sent())
        assertEquals(emptyList(), state.asked)
        ask(ann, value(2), 89_999)
        assertEquals(ann, asked.peer)
    }

    @Test
    fun aPhoneThatShowsNoCodeSaysNothing() {
        assertEquals(emptyList(), ask(ann, value(7)))
        on(VerifyEvent.ScreenOn)
        val code = state.current!!
        on(VerifyEvent.ScreenOn)
        on(VerifyEvent.ScreenOff)
        assertEquals(code, state.current, "another screen still shows it")
        on(VerifyEvent.ScreenOff)
        assertNull(state.current)
        assertEquals(emptyList(), ask(ann, code))
        on(VerifyEvent.ScreenOn)
        assertEquals(listOf(ann to unknown(code)), ask(ann, code).sent(), "a closed code does not come back")
        // A value that was drawn while the screen closed is not shown.
        on(VerifyEvent.ScreenOff)
        on(VerifyEvent.NewValue(value(50), 0))
        assertNull(state.current)
    }

    @Test
    fun theUserAnswersOnceAndInTime() {
        on(VerifyEvent.ScreenOn)
        ask(ann, state.current!!)
        val id = asked.id
        assertEquals(false, answer(id, match = true, now = 60_000), "too late")
        assertEquals(false, answer(99, match = true))
        assertIs<VerifyEffect.Store>(on(VerifyEvent.Answer(id, true, 1) {}).single())
        assertIs<VerifyEffect.Refuse>(on(VerifyEvent.Answer(id, false, 1) {}).single(), "a second tap")
        on(VerifyEvent.Stored(id, true, ok = false, now = 2))
        assertIs<VerifyEffect.Store>(on(VerifyEvent.Answer(id, true, 3) {}).single(), "not stored: again")
        on(VerifyEvent.Fired(VerifyTimer.AskedOver(id), 60_000))
        assertEquals(id, asked.id, "it was answered in time")
        assertIs<InnerPayload.VerifyConfirm>(on(VerifyEvent.Stored(id, true, ok = true, now = 60_001)).sent().single().second)
        assertEquals(false, answer(id, match = true))

        // The time ran out while it was not stored: nothing is left to answer, nor a place taken.
        rotate(60_000)
        ask(ben, state.current!!, 60_000)
        on(VerifyEvent.Answer(asked.id, true, 60_001) {})
        on(VerifyEvent.Fired(VerifyTimer.AskedOver(asked.id), 120_000))
        on(VerifyEvent.Stored(asked.id, true, ok = false, now = 120_001))
        assertEquals(emptyList(), state.asked)
    }

    @Test
    fun aQuestionEndsByItselfWithABlockAndWithTheMesh() {
        for (end in listOf(VerifyEvent.Fired(VerifyTimer.AskedOver(1), 60_000), VerifyEvent.Blocked(ann), VerifyEvent.MeshOff)) {
            state = VerifyState()
            on(VerifyEvent.ScreenOn)
            val code = state.current!!
            ask(ann, code)
            on(end)
            assertEquals(emptyList(), state.asked, "$end")
            assertEquals(false, answer(1, match = true, now = 1))
            assertTrue(on(VerifyEvent.Stored(1, true, ok = true, now = 1)).isEmpty(), "nothing goes out any more")
        }
        // Somebody else's question stays when Ann is blocked.
        state = VerifyState()
        on(VerifyEvent.ScreenOn)
        ask(ben, state.current!!)
        on(VerifyEvent.Blocked(ann))
        assertEquals(ben, asked.peer)
    }

    @Test
    fun aNeighborThatFloodsGetsItsShareOnly() {
        on(VerifyEvent.ScreenOn)
        repeat(20) { ask(ann, state.current!!, now = 10L * it) }
        assertEquals(1, state.asked.size, "one question at a time")
        assertEquals(VerifyReducer.MAX_QUESTIONS.toLong(), asked.id)
        assertEquals(20L - VerifyReducer.MAX_QUESTIONS, state.limited)
        val answers = (1..200).sumOf { ask(ann, value(100), 300).sent().size }
        assertEquals(VerifyReducer.MAX_ANSWERS, answers)
        ask(ben, state.current!!, 300)
        assertEquals(setOf(ann, ben), state.asked.map { it.peer }.toSet(), "others are not hurt")
        ask(ann, state.current!!, 60_000)
        assertEquals(VerifyReducer.MAX_QUESTIONS + 2L, state.asked.last().id, "a minute later")
    }

    @Test
    fun manyNeighborsCannotFillTheScreen() {
        on(VerifyEvent.ScreenOn)
        repeat(10) { ask(PeerId(100L + it), state.current!!) }
        assertEquals(VerifyReducer.MAX_ASKED, state.asked.size)
        assertEquals(10L - VerifyReducer.MAX_ASKED, state.limited)
        repeat(100) { rotate(it.toLong()) }
        assertEquals(VerifyReducer.MAX_SHOWN, state.shown.size)
    }

    @Test
    fun theScannerAsksAgainUntilAnsweredOrAMinuteIsOver() {
        val code = value(9)
        assertEquals(listOf(ben to InnerPayload.VerifyRequest(code)), on(VerifyEvent.ScanBegins(1, ben, code, 0)).sent())
        assertEquals(listOf(ben to InnerPayload.VerifyRequest(code)), on(VerifyEvent.Fired(VerifyTimer.ScanAgain(1), 3_000)).sent())
        assertEquals(ScanResult.NoAnswer, on(VerifyEvent.Fired(VerifyTimer.ScanOver(1), 60_000)).ended())
        assertEquals(emptyList(), on(VerifyEvent.Fired(VerifyTimer.ScanAgain(1), 60_000)))
        assertNull(on(VerifyEvent.Reply(ben, code, ScanResult.Confirmed)).ended(), "too late")
    }

    @Test
    fun onlyTheScannedPeerWithTheScannedValueAnswers() {
        on(VerifyEvent.ScanBegins(1, ben, value(9), 0))
        assertNull(on(VerifyEvent.Reply(ann, value(9), ScanResult.Confirmed)).ended())
        assertNull(on(VerifyEvent.Reply(ben, value(8), ScanResult.Confirmed)).ended())
        assertEquals(ScanResult.Confirmed, on(VerifyEvent.Reply(ben, value(9), ScanResult.Confirmed)).ended())
        assertNull(on(VerifyEvent.Reply(ben, value(9), ScanResult.Different)).ended(), "once")
    }

    @Test
    fun aScanEndsWithANewOneTheBlockAndTheMeshAndNotByAnOldLeave() {
        on(VerifyEvent.ScanBegins(1, ben, value(9), 0))
        assertEquals(VerifyEffect.ScanEnds(1, ScanResult.NoAnswer), on(VerifyEvent.ScanBegins(2, ann, value(8), 0)).filterIsInstance<VerifyEffect.ScanEnds>().single())
        on(VerifyEvent.ScanLeft(1))
        assertEquals(2, state.scan?.id)
        on(VerifyEvent.Blocked(ben))
        assertEquals(2, state.scan?.id)
        assertEquals(ScanResult.Blocked, on(VerifyEvent.Blocked(ann)).ended())
        on(VerifyEvent.ScanBegins(3, ann, value(8), 0))
        assertEquals(ScanResult.NotNear, on(VerifyEvent.MeshOff).ended())
        on(VerifyEvent.ScanBegins(4, ann, value(8), 0))
        on(VerifyEvent.ScanLeft(4))
        assertNull(on(VerifyEvent.Reply(ann, value(8), ScanResult.Confirmed)).ended())
    }

    private fun List<VerifyEffect>.ended() = filterIsInstance<VerifyEffect.ScanEnds>().singleOrNull()?.result
}
