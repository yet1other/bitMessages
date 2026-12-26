package com.yet1other.bit.feature.verify

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.essenty.lifecycle.stop
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.verify.CheckCode
import com.yet1other.bit.domain.verify.MyCode
import com.yet1other.bit.domain.verify.SafetyNumber
import com.yet1other.bit.domain.verify.ScanStep
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.domain.verify.VerifiedPeer
import com.yet1other.bit.domain.verify.VerifyRequest
import com.yet1other.bit.feature.verify.ConfirmCodeComponent.Output
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The real question in the slot of one or two screens. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConfirmCodeSlotTest {
    private val sam = PreviewConfirmCodeComponent.SAM
    private val eve = sam.copy(id = PeerId(0x1B09_0000_0000_0002), nickname = "Eve")
    private val asked = MutableStateFlow<VerifyRequest?>(null)
    private val answers = mutableListOf<Pair<Long, Boolean>>()

    /** What the core asks next, in the same step that takes the answer. */
    private var next: VerifyRequest? = null
    private var stored = CompletableDeferred(true)
    private val verification = object : VerificationRepository {
        override val myCode: Flow<MyCode> = emptyFlow()
        override fun scan(text: String, expected: PeerId?): Flow<ScanStep> = emptyFlow()
        override val request: Flow<VerifyRequest?> = asked
        override suspend fun answer(request: VerifyRequest, match: Boolean): Boolean {
            answers += request.id to match
            asked.value = next
            return stored.await()
        }
        override fun safetyNumber(peer: PeerId): Flow<SafetyNumber?> = emptyFlow()
        override suspend fun confirmSafetyNumber(peer: PeerId): Boolean = false
        override suspend fun unverify(peer: PeerId): Boolean = true
        override val verified: Flow<List<VerifiedPeer>> = emptyFlow()
    }
    private val dispatcher = UnconfinedTestDispatcher()
    private val lifecycle = LifecycleRegistry()
    private val other = LifecycleRegistry()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        lifecycle.resume()
        other.resume()
    }

    @AfterTest
    fun tearDown() {
        lifecycle.destroy()
        other.destroy()
        Dispatchers.resetMain()
    }

    private fun request(id: Long, peer: Peer) =
        VerifyRequest(id, peer, List(8) { "7C41" }, CheckCode(listOf("A7F3", "09C2")))

    private fun slot(lifecycle: LifecycleRegistry = this.lifecycle, told: MutableList<Output.Answered> = mutableListOf()) =
        DefaultComponentContext(lifecycle).confirmCodeSlot("dialog", verification, DefaultConfirmCodeComponentFactory(verification), { it }) { told += it }

    private val Value<ChildSlot<*, ConfirmCodeComponent>>.question: ConfirmCodeComponent? get() = value.child?.instance

    private fun aSecond() {
        dispatcher.scheduler.advanceTimeBy(1_000)
        dispatcher.scheduler.runCurrent()
    }

    @Test
    fun theNextPersonGetsAQuestionOfTheirOwnAndATapForTheFirstAnswersNothing() {
        val slot = slot()
        asked.value = request(1, sam)
        aSecond()
        val ofSam = slot.question!!
        assertEquals(true, ofSam.model.value.canAnswer)

        // With no null between.
        asked.value = request(2, eve)
        val ofEve = slot.question!!
        assertNotSame(ofSam, ofEve)
        assertEquals("Eve", ofEve.model.value.peer.name.nickname)
        ofSam.onMatchClicked()
        ofEve.onMatchClicked()
        assertEquals(emptyList(), answers)

        aSecond()
        ofEve.onMatchClicked()
        assertEquals(listOf(2L to true), answers)
    }

    @Test
    fun aSecondTapAfterTheFirstAnswerIsNoAnswerForTheNext() {
        val told = mutableListOf<Output.Answered>()
        val slot = slot(told = told)
        next = request(2, eve)
        asked.value = request(1, sam)
        aSecond()

        slot.question!!.onMatchClicked()
        slot.question!!.onMatchClicked()

        assertEquals(listOf(1L to true), answers)
        assertEquals(listOf<Output.Answered>(Output.Matched(sam)), told)
        assertEquals("Eve", slot.question!!.model.value.peer.name.nickname)
    }

    @Test
    fun theNextQuestionWaitsUntilTheAnswerIsStoredSoNoResultIsLost() {
        val told = mutableListOf<Output.Answered>()
        val slot = slot(told = told)
        stored = CompletableDeferred()
        next = request(2, eve)
        asked.value = request(1, sam)
        aSecond()
        val ofSam = slot.question

        ofSam!!.onDifferentClicked()
        assertSame(ofSam, slot.question)
        assertEquals(emptyList(), told)

        stored.complete(true)
        assertEquals(listOf<Output.Answered>(Output.Different(sam)), told)
        assertEquals("Eve", slot.question!!.model.value.peer.name.nickname)
    }

    @Test
    fun anAnsweredQuestionThatComesOnceMoreDoesNotOpenAgain() {
        val slot = slot()
        asked.value = request(1, sam)
        aSecond()
        slot.question!!.onMatchClicked()

        asked.value = request(1, sam.copy(verified = true))

        assertNull(slot.question)
    }

    @Test
    fun ofTwoScreensOneAnswersAndTheQuestionOfTheOtherGoes() {
        val told = mutableListOf<Output.Answered>()
        val toldOther = mutableListOf<Output.Answered>()
        val slot = slot(told = told)
        val otherSlot = slot(other, toldOther)
        asked.value = request(1, sam)
        aSecond()
        assertNotSame(slot.question!!, otherSlot.question!!)

        slot.question!!.onMatchClicked()

        assertNull(slot.question)
        assertNull(otherSlot.question)
        assertEquals(listOf(1L to true), answers)
        assertEquals(1, told.size)
        assertEquals(emptyList(), toldOther)
    }

    @Test
    fun aScreenNobodySeesAsksNothing() {
        val slot = slot()
        lifecycle.stop()
        asked.value = request(1, sam)
        assertNull(slot.question)

        lifecycle.resume()
        assertEquals(false, slot.question!!.model.value.canAnswer)
    }
}
