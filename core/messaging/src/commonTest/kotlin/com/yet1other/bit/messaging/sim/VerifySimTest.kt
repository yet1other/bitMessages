package com.yet1other.bit.messaging.sim

import com.yet1other.bit.crypto.VerifyCode
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.wire.PacketType
import com.yet1other.bit.messaging.ScanProgress
import com.yet1other.bit.messaging.ShownCode
import com.yet1other.bit.messaging.VerifyQuestion
import com.yet1other.bit.messaging.inner.InnerPayload
import com.yet1other.bit.testing.SimAir
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** Two people verify each other (ADR-013) over the real stack on the simulated air: A scans what B shows. */
@OptIn(ExperimentalCoroutinesApi::class)
class VerifySimTest {
    /** The verify page of a phone. */
    private class Page(private val test: TestScope, val node: SimNode) {
        var code: ShownCode? = null
        /** What the screen shows now, and everything it showed. */
        var question: VerifyQuestion? = null
        val questions = mutableListOf<VerifyQuestion>()
        val steps = mutableListOf<ScanProgress>()
        val over get() = steps.lastOrNull() as? ScanProgress.Over
        val checkCode get() = (steps.first() as ScanProgress.Waiting).checkCode
        private val verification = node.runtime.verification

        init {
            test.backgroundScope.launch { verification.question.collect { question = it?.also(questions::add) } }
            test.runCurrent()
        }

        fun show(): Job = test.backgroundScope.launch { verification.codes.collect { code = it } }.also { test.runCurrent() }

        fun scan(text: String, expected: PeerId? = null): Job {
            steps.clear()
            return test.backgroundScope.launch { verification.scan(text, expected).collect(steps::add) }.also { test.runCurrent() }
        }

        suspend fun answer(match: Boolean) = verification.answer(questions.last().id, match).also { test.runCurrent() }
        suspend fun verified(other: Page) = node.row(other.node.self)?.verified ?: false
    }

    private class Two(val air: SimAir, val a: Page, val b: Page)

    /** Loses what this phone receives in its sessions. */
    private class Deaf {
        var on = false
        fun wrap(router: MeshRouter): MeshRouter = object : MeshRouter by router {
            override val received = router.received.filter { !on || it.type != PacketType.NoiseTransport }
        }
    }

    private suspend fun TestScope.bound(a: SimNode, b: SimNode) = awaitUntil("both proved their link", maxMs = 120_000) {
        b.self in a.sessions.bound.value && a.self in b.sessions.bound.value
    }

    private suspend fun TestScope.two(seed: Long, deafA: Deaf = Deaf()): Two {
        val air = SimAir(backgroundScope, seed) { testScheduler.currentTime }
        val a = SimNode("A", air, this, seed * 31 + 1, wrapRouter = deafA::wrap).also { it.start() }
        val b = SimNode("B", air, this, seed * 31 + 2).also { it.start() }
        bound(a, b)
        advanceTimeBy(5_000)
        runCurrent()
        return Two(air, Page(this, a), Page(this, b))
    }

    private suspend fun TestScope.asked(p: Two) = awaitUntil("B is asked", maxMs = 20_000) { p.b.questions.isNotEmpty() }
    private suspend fun TestScope.over(page: Page, maxMs: Long = 20_000) = awaitUntil("the scan is over", maxMs) { page.over != null }
    private suspend fun verified(p: Two) = p.a.verified(p.b) to p.b.verified(p.a)

    @Test
    fun bothAreVerifiedAfterOneScanAndOneAnswer() = runTest(timeout = 10.minutes) {
        val p = two(901)
        p.b.show()
        val shown = p.b.code!!
        p.a.scan(shown.text, expected = p.b.node.self)
        asked(p)
        val question = p.b.questions.single()
        assertEquals(p.a.node.self, question.peer)
        assertEquals(p.a.checkCode, question.checkCode, "both people see the same")
        assertNotEquals(shown.text, p.b.code!!.text, "a new code at once")
        assertEquals(false to false, verified(p), "nobody before the answer")

        assertTrue(p.b.answer(match = true))
        assertTrue(p.b.verified(p.a))
        over(p.a)
        assertEquals(ScanProgress.Verified(p.b.node.self), p.a.over)
        assertEquals(true to true, verified(p))
        assertEquals(null, p.b.question)
        assertFalse(p.b.answer(match = false), "answered once")
        assertEquals(true to true, verified(p))
        advanceTimeBy(3.minutes)
        assertEquals(1, p.b.questions.size)
    }

    @Test
    fun aDifferentCodeVerifiesNobodyAndTakesAnOlderMarkAway() = runTest(timeout = 10.minutes) {
        val p = two(902)
        for ((one, other) in listOf(p.a to p.b, p.b to p.a)) {
            val keys = one.node.sessions.establishedPeer(other.node.self)!!
            assertFalse(one.node.runtime.verification.confirm(other.node.self, keys.fingerprint.copyOf().also { it[20]++ }), "other keys with the same id")
            assertTrue(one.node.runtime.verification.confirm(other.node.self, keys.fingerprint))
        }
        assertEquals(true to true, verified(p))
        p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        assertTrue(p.b.answer(match = false))
        over(p.a)
        assertEquals(ScanProgress.SawDifferentCode(p.b.node.self), p.a.over)
        assertEquals(false to false, verified(p))
    }

    @Test
    fun whatIsNotTheCodeOfThatPersonIsRefusedAtOnce() = runTest(timeout = 10.minutes) {
        val p = two(903)
        p.b.show()
        p.a.show()
        p.a.scan("https://example.org")
        assertEquals(listOf<ScanProgress>(ScanProgress.Failed.NotACode), p.a.steps)
        p.a.scan(p.a.code!!.text)
        assertEquals(listOf<ScanProgress>(ScanProgress.Failed.Yours), p.a.steps)
        p.a.scan(p.b.code!!.text, expected = PeerId(5))
        assertEquals(listOf<ScanProgress>(ScanProgress.OtherPerson(p.b.node.self)), p.a.steps)
        advanceTimeBy(5_000)
        assertTrue(p.b.questions.isEmpty(), "B hears of none")
    }

    @Test
    fun twoHopsAwayIsNotNearWhateverIsSent() = runTest(timeout = 10.minutes) {
        val air = SimAir(backgroundScope, 904) { testScheduler.currentTime }
        air.setInRange("A", "B", false)
        val a = SimNode("A", air, this, 904L * 31 + 1).also { it.start() }
        val r = SimNode("R", air, this, 904L * 31 + 3).also { it.start() }
        val b = SimNode("B", air, this, 904L * 31 + 2).also { it.start() }
        bound(a, r)
        bound(b, r)
        a.send(a.chatWith(b), "hi")
        awaitUntil("a session over R", maxMs = 5 * 60_000) { a.sentStatus()["hi"] == "DELIVERED" }
        val (atA, atB) = Page(this, a) to Page(this, b)
        atB.show()
        val text = atB.code!!.text
        atA.scan(text)
        assertEquals(listOf<ScanProgress>(ScanProgress.Failed.NotNear), atA.steps)

        // A build that asks all the same.
        val value = InnerPayload.OneTimeValue(VerifyCode.read(text)!!.oneTimeValue)
        a.sessions.send(b.self, InnerPayload.encode(InnerPayload.VerifyRequest(value)))
        awaitUntil("it came", maxMs = 30_000) { b.runtime.diagnostics().inbox.verifyNotNear == 1L }
        assertTrue(atB.questions.isEmpty())
        assertEquals(text, atB.code!!.text, "not used up")
        b.sessions.send(a.self, InnerPayload.encode(InnerPayload.VerifyConfirm(value)))
        advanceTimeBy(10_000)
        assertFalse(atA.verified(atB))
    }

    /** R tells each of the two that it is the other one and passes everything on with no hop counted. The nonces of its links are its own. */
    @Test
    fun aRelayThatPassesForEachOfThemFailsAtTheBind() = runTest(timeout = 10.minutes) {
        val air = SimAir(backgroundScope, 905) { testScheduler.currentTime }
        air.setInRange("A", "B", false)
        val names = MutableStateFlow<Map<String, PeerId>>(emptyMap())
        fun passesFor(other: String): (MeshRouter) -> MeshRouter = { router ->
            object : MeshRouter by router {
                override val neighborLinks = combine(router.neighborLinks, names) { links, ids ->
                    val link = links[ids["R"]]
                    if (link == null) links else links + (ids.getValue(other) to link)
                }.stateIn(backgroundScope, SharingStarted.Eagerly, emptyMap<PeerId, LinkId>())
            }
        }
        val a = SimNode("A", air, this, 905L * 31 + 1, wrapRouter = passesFor("B")).also { it.start() }
        val r = SimNode("R", air, this, 905L * 31 + 3).also { it.start() }
        val b = SimNode("B", air, this, 905L * 31 + 2, wrapRouter = passesFor("A")).also { it.start() }
        a.tamper = { if (it.sender == b.self) it.copy(hops = 0) else it }
        b.tamper = { if (it.sender == a.self) it.copy(hops = 0) else it }
        names.value = mapOf("A" to a.self, "B" to b.self, "R" to r.self)
        awaitUntil("a session that looks direct, and a bind of each", maxMs = 5 * 60_000) {
            b.self in a.sessions.established.value && a.self in b.sessions.established.value &&
                a.runtime.diagnostics().sessions.bindsRefused > 0 && b.runtime.diagnostics().sessions.bindsRefused > 0
        }
        advanceTimeBy(60_000)
        assertFalse(b.self in a.sessions.bound.value || a.self in b.sessions.bound.value)
        val (atA, atB) = Page(this, a) to Page(this, b)
        atB.show()
        atA.scan(atB.code!!.text)
        assertEquals(listOf<ScanProgress>(ScanProgress.Failed.NotNear), atA.steps)
        val value = InnerPayload.OneTimeValue(VerifyCode.read(atB.code!!.text)!!.oneTimeValue)
        a.sessions.send(b.self, InnerPayload.encode(InnerPayload.VerifyRequest(value)))
        awaitUntil("it came", maxMs = 30_000) { b.runtime.diagnostics().inbox.verifyNotNear == 1L }
        assertTrue(atB.questions.isEmpty())
    }

    @Test
    fun anOldOrUsedCodeIsTooOldAndACodeIsUsedOnce() = runTest(timeout = 10.minutes) {
        val p = two(906)
        p.b.show()
        val first = p.b.code!!.text
        advanceTimeBy(61_000)
        p.a.scan(first)
        over(p.a)
        assertEquals(ScanProgress.Failed.TooOld, p.a.over)

        val used = p.b.code!!.text
        p.a.scan(used)
        asked(p)
        // Somebody else photographed the same code.
        val c = SimNode("C", p.air, this, 906L * 31 + 5).also { it.start() }
        bound(c, p.b.node)
        val atC = Page(this, c)
        atC.scan(used)
        over(atC)
        assertEquals(ScanProgress.Failed.TooOld, atC.over)
        assertTrue(p.b.questions.none { it.peer == c.self })
    }

    @Test
    fun aCodeIsWorthNothingOnceItsPageIsClosed() = runTest(timeout = 10.minutes) {
        val p = two(919)
        val page = p.b.show()
        val text = p.b.code!!.text
        page.cancel()
        runCurrent()
        p.a.scan(text)
        advanceTimeBy(40_000)
        assertTrue(p.b.questions.isEmpty())
        assertEquals(text, p.b.code!!.text, "and no new one is made")
        over(p.a, maxMs = 30_000)
        assertEquals(ScanProgress.Failed.NoAnswer, p.a.over)
    }

    @Test
    fun aLostConfirmIsAskedForAgain() = runTest(timeout = 10.minutes) {
        val deaf = Deaf()
        val p = two(907, deaf)
        p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        deaf.on = true
        assertTrue(p.b.answer(match = true))
        advanceTimeBy(20_000)
        assertEquals(true, p.b.verified(p.a))
        assertEquals(null, p.a.over)
        deaf.on = false
        over(p.a)
        assertEquals(ScanProgress.Verified(p.b.node.self), p.a.over)
        assertEquals(true to true, verified(p))
        assertEquals(1, p.b.questions.size, "the user is not asked twice")
    }

    @Test
    fun aConfirmThatNeverComesVerifiesOnlyTheOtherSide() = runTest(timeout = 10.minutes) {
        val deaf = Deaf()
        val p = two(908, deaf)
        p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        deaf.on = true
        assertTrue(p.b.answer(match = true))
        over(p.a, maxMs = 61_000)
        deaf.on = false
        assertEquals(ScanProgress.Failed.NoAnswer, p.a.over)
        advanceTimeBy(60_000)
        assertEquals(false to true, verified(p))
    }

    @Test
    fun whoLeavesTheScanIsNotVerifiedByALateAnswer() = runTest(timeout = 10.minutes) {
        val p = two(909)
        p.b.show()
        val scan = p.a.scan(p.b.code!!.text)
        asked(p)
        scan.cancel()
        runCurrent()
        assertTrue(p.b.answer(match = true))
        advanceTimeBy(20_000)
        assertEquals(false to true, verified(p))
    }

    @Test
    fun nobodyAnswersAndTheQuestionIsOverAfterAMinute() = runTest(timeout = 10.minutes) {
        val p = two(910)
        p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        over(p.a, maxMs = 61_000)
        assertEquals(ScanProgress.Failed.NoAnswer, p.a.over)
        advanceTimeBy(5_000)
        assertEquals(null, p.b.question)
        assertFalse(p.b.answer(match = true))
        assertEquals(false to false, verified(p))
    }

    /** Two people scan B, and A scans again before B answered. */
    @Test
    fun oneQuestionAtATimeAndTheNextFollows() = runTest(timeout = 10.minutes) {
        val p = two(921)
        val c = SimNode("C", p.air, this, 921L * 31 + 5).also { it.start() }
        bound(c, p.b.node)
        val atC = Page(this, c)
        val page = p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        val first = p.b.question!!
        atC.scan(p.b.code!!.text)
        advanceTimeBy(5_000)
        assertEquals(first, p.b.question, "C waits for its turn")
        p.a.scan(p.b.code!!.text)
        awaitUntil("C's", maxMs = 20_000) { p.b.question?.peer == c.self }
        page.cancel()
        runCurrent()
        assertEquals(c.self, p.b.question?.peer, "its page takes the place of the code")
        assertTrue(p.b.answer(match = true))
        assertEquals(p.a.node.self, p.b.question?.peer)
        assertNotEquals(first.id, p.b.question?.id)
        assertEquals(p.a.checkCode, p.b.question?.checkCode)
        assertTrue(p.b.answer(match = true))
        assertEquals(null, p.b.question)
        over(p.a)
        over(atC)
        assertEquals(true to true, verified(p))
        assertTrue(atC.verified(p.b))
    }

    @Test
    fun aBlockedPersonIsNotAskedAboutAndNotTold() = runTest(timeout = 10.minutes) {
        val p = two(911)
        val (a, b) = p.a.node to p.b.node
        assertTrue(b.runtime.block(a.self))
        p.b.show()
        p.a.scan(p.b.code!!.text)
        over(p.a, maxMs = 61_000)
        assertEquals(ScanProgress.Failed.NoAnswer, p.a.over)
        assertTrue(p.b.questions.isEmpty())
        val keys = b.sessions.establishedPeer(a.self)!!
        assertFalse(b.runtime.verification.confirm(a.self, keys.fingerprint), "nor by the safety number")
        p.a.show()
        p.b.scan(p.a.code!!.text)
        assertEquals(listOf<ScanProgress>(ScanProgress.Failed.Blocked), p.b.steps)
        assertEquals(false to false, verified(p))
    }

    @Test
    fun aBlockInTheMiddleEndsBothSides() = runTest(timeout = 10.minutes) {
        val p = two(912)
        val (a, b) = p.a.node to p.b.node
        p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        assertTrue(b.runtime.block(a.self))
        runCurrent()
        assertEquals(null, p.b.question)
        assertFalse(p.b.answer(match = true))
        assertTrue(a.runtime.block(b.self))
        runCurrent()
        assertEquals(ScanProgress.Failed.Blocked, p.a.over)
        assertEquals(false to false, verified(p))
    }

    @Test
    fun aNewLinkInTheMiddleDoesNotMatter() = runTest(timeout = 10.minutes) {
        val p = two(913)
        p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        p.air.dropLinks("A", "B")
        runCurrent()
        assertTrue(p.a.node.sessions.bound.value.isEmpty())
        assertEquals(p.b.questions.single(), p.b.question, "it stays up")
        assertTrue(p.b.answer(match = true), "the user answers meanwhile")
        over(p.a, maxMs = 60_000)
        assertEquals(ScanProgress.Verified(p.b.node.self), p.a.over)
        assertEquals(true to true, verified(p))
    }

    @Test
    fun aStopOfTheMeshEndsItAndTheCodeStaysUp() = runTest(timeout = 10.minutes) {
        val p = two(914)
        p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        backgroundScope.launch { p.a.node.runtime.stop() }
        backgroundScope.launch { p.b.node.runtime.stop() }
        over(p.a)
        assertEquals(ScanProgress.Failed.NotNear, p.a.over)
        awaitUntil("both stopped", maxMs = 60_000) { p.a.node.runtime.self == null && p.b.node.runtime.self == null }
        assertEquals(null, p.b.question)
        assertFalse(p.b.answer(match = true))
        val before = p.b.code!!.text
        advanceTimeBy(31_000)
        assertNotEquals(before, p.b.code!!.text, "it needs no mesh")

        p.a.node.runtime.start()
        p.b.node.runtime.start()
        awaitUntil("again side by side", maxMs = 120_000) {
            p.a.node.runtime.self != null && p.b.node.runtime.self != null && p.b.node.self in p.a.node.sessions.bound.value && p.a.node.self in p.b.node.sessions.bound.value
        }
        p.a.scan(p.b.code!!.text)
        awaitUntil("asked again", maxMs = 20_000) { p.b.questions.size == 2 }
        assertTrue(p.b.answer(match = true))
        over(p.a)
        assertEquals(true to true, verified(p))
    }

    @Test
    fun anAppThatStartedAgainKnowsNoCodeOfBefore() = runTest(timeout = 10.minutes) {
        val p = two(915)
        p.b.show()
        val text = p.b.code!!.text
        p.a.scan(text)
        asked(p)
        p.b.node.kill()
        p.b.node.start()
        bound(p.a.node, p.b.node)
        val again = Page(this, p.b.node).also { it.show() }
        over(p.a, maxMs = 61_000)
        assertTrue(p.a.over == ScanProgress.Failed.TooOld || p.a.over == ScanProgress.Failed.NoAnswer)
        assertTrue(again.questions.isEmpty())
        assertEquals(false to false, verified(p))
    }

    @Test
    fun bothCanScanEachOtherAtTheSameTime() = runTest(timeout = 10.minutes) {
        val p = two(916)
        p.a.show()
        p.b.show()
        val (ofA, ofB) = p.a.code!!.text to p.b.code!!.text
        p.a.scan(ofB)
        p.b.scan(ofA)
        awaitUntil("both asked", maxMs = 20_000) { p.a.questions.isNotEmpty() && p.b.questions.isNotEmpty() }
        assertEquals(p.a.checkCode, p.b.questions.single().checkCode)
        assertEquals(p.b.checkCode, p.a.questions.single().checkCode)
        assertTrue(p.a.answer(match = true))
        assertTrue(p.b.answer(match = true))
        over(p.a)
        over(p.b)
        assertIs<ScanProgress.Verified>(p.a.over)
        assertIs<ScanProgress.Verified>(p.b.over)
        assertEquals(true to true, verified(p))
    }

    @Test
    fun whatTheDatabaseRefusesIsNotConfirmedToThePeer() = runTest(timeout = 10.minutes) {
        val p = two(917)
        p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        p.b.node.disk.full()
        assertFalse(p.b.answer(match = true))
        advanceTimeBy(10_000)
        assertEquals(null, p.a.over)
        p.b.node.disk.works()
        p.a.node.disk.full()
        assertTrue(p.b.answer(match = true), "it can be answered again")
        over(p.a)
        assertEquals(ScanProgress.Failed.NotStored, p.a.over)
        p.a.node.disk.works()
        assertEquals(false to true, verified(p))
    }

    /** Both were verified before, and A's disk refuses at the moment B says "different". */
    @Test
    fun aMarkThatADifferentCodeSpeaksAgainstGoesAsSoonAsTheDatabaseTakesIt() = runTest(timeout = 10.minutes) {
        for (verifiedAgain in listOf(false, true)) {
            val p = two(920)
            val keys = p.a.node.sessions.establishedPeer(p.b.node.self)!!
            assertTrue(p.a.node.runtime.verification.confirm(p.b.node.self, keys.fingerprint))
            p.b.show()
            p.a.scan(p.b.code!!.text)
            asked(p)
            p.a.node.disk.full()
            assertTrue(p.b.answer(match = false))
            over(p.a)
            assertEquals(ScanProgress.SawDifferentCode(p.b.node.self), p.a.over, "the scan does not wait for the disk")
            assertTrue(p.a.verified(p.b), "not stored yet")
            p.a.node.disk.works()
            // What the user confirms in between is newer than what waits.
            if (verifiedAgain) assertTrue(p.a.node.runtime.verification.confirm(p.b.node.self, keys.fingerprint))
            advanceTimeBy(61_000)
            assertEquals(verifiedAgain, p.a.verified(p.b))
            p.a.node.kill()
            p.b.node.kill()
        }
    }

    @Test
    fun aWipeLeavesNobodyWaiting() = runTest(timeout = 10.minutes) {
        val p = two(918)
        p.b.show()
        p.a.scan(p.b.code!!.text)
        asked(p)
        p.b.node.wipeGate.seal()
        assertFalse(p.b.answer(match = true))
        advanceTimeBy(5_000)
        assertEquals(null, p.a.over)
        assertFalse(p.b.verified(p.a))
    }
}
