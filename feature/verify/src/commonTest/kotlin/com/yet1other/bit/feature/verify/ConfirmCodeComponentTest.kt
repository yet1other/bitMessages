package com.yet1other.bit.feature.verify

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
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

@OptIn(ExperimentalCoroutinesApi::class)
class ConfirmCodeComponentTest {

    private val sam = PreviewConfirmCodeComponent.SAM
    private val asked = MutableStateFlow<VerifyRequest?>(request(1, nickname = null))
    private val answers = mutableListOf<Pair<Long, Boolean>>()
    private val unverified = mutableListOf<PeerId>()
    private var forgotten = true
    private var answered = CompletableDeferred(true)
    private val dispatcher = UnconfinedTestDispatcher()
    private val verification = object : VerificationRepository {
        override val myCode: Flow<MyCode> = emptyFlow()
        override fun scan(text: String, expected: PeerId?): Flow<ScanStep> = emptyFlow()
        override val request: Flow<VerifyRequest?> = asked
        override suspend fun answer(request: VerifyRequest, match: Boolean): Boolean {
            answers += request.id to match
            // As the real one: the question is over before the answer is stored.
            asked.value = null
            return answered.await()
        }
        override fun safetyNumber(peer: PeerId): Flow<SafetyNumber?> = emptyFlow()
        override suspend fun confirmSafetyNumber(peer: PeerId): Boolean = false
        override suspend fun unverify(peer: PeerId): Boolean {
            unverified += peer
            return forgotten
        }
        override val verified: Flow<List<VerifiedPeer>> = emptyFlow()
    }
    private val lifecycle = LifecycleRegistry()
    private val outputs = mutableListOf<Output>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        lifecycle.resume()
    }

    @AfterTest
    fun tearDown() {
        lifecycle.destroy()
        Dispatchers.resetMain()
    }

    private fun request(id: Long, nickname: String?) =
        VerifyRequest(id, sam.copy(nickname = nickname), listOf("7C41", "E0B2", "5A9D", "33F8", "C1E6", "08AB", "92D4", "6F17"), CheckCode(listOf("A7F3", "09C2")))

    /** Just opened: it takes no answer yet. */
    private fun opened() = DefaultConfirmCodeComponentFactory(verification)(DefaultComponentContext(lifecycle), asked.value!!) { outputs += it }

    private fun confirm() = opened().also { pass(1_000) }

    private fun pass(millis: Long) {
        dispatcher.scheduler.advanceTimeBy(millis)
        dispatcher.scheduler.runCurrent()
    }

    @Test
    fun theFirstSecondTakesNoAnswer() {
        val confirm = opened()
        pass(999)
        assertEquals(false, confirm.model.value.canAnswer)
        confirm.onMatchClicked()
        confirm.onDifferentClicked()
        // A name that arrives does not start the second anew, and does not end it.
        asked.value = request(1, "Sam K.")
        assertEquals(false, confirm.model.value.canAnswer)
        assertEquals(emptyList(), answers)

        pass(1)
        assertEquals(true, confirm.model.value.canAnswer)
        confirm.onMatchClicked()
        assertEquals(listOf(1L to true), answers)
    }

    @Test
    fun itNamesThePersonWithTheStartOfTheFingerprintAndANameCanStillArrive() {
        val confirm = confirm()
        assertEquals(PersonToVerify(sam.copy(nickname = null).name, sam.avatar, listOf("7C41", "E0B2")), confirm.model.value.peer)
        assertEquals(listOf("A7F3", "09C2"), confirm.model.value.checkCode)

        asked.value = request(1, "Sam K.")

        assertEquals("Sam K.", confirm.model.value.peer.name.nickname)
        assertEquals(emptyList(), outputs)
    }

    @Test
    fun anAnswerIsGivenOnceAndToldOnlyWhenItIsStored() {
        answered = CompletableDeferred()
        val confirm = confirm()

        confirm.onMatchClicked()
        confirm.onDifferentClicked()
        assertEquals(emptyList(), outputs)

        answered.complete(true)
        assertEquals(listOf(1L to true), answers)
        assertEquals(listOf<Output>(Output.Matched(sam.copy(nickname = null))), outputs)
    }

    @Test
    fun aMatchThatCameTooLateCountsForNothing() {
        answered = CompletableDeferred(false)
        confirm().onMatchClicked()

        assertEquals(listOf<Output>(Output.TooLate(sam.copy(nickname = null))), outputs)
        assertEquals(emptyList(), unverified)
    }

    @Test
    fun differentCodesWarnAlsoWhenTheAnswerCameTooLateAndTakeAnEarlierMarkBack() {
        val peer = sam.copy(nickname = null)
        confirm().onDifferentClicked()
        assertEquals(listOf<Output>(Output.Different(peer)), outputs)
        // The answer itself ends it.
        assertEquals(emptyList(), unverified)

        answered = CompletableDeferred(false)
        asked.value = request(2, null)
        confirm().onDifferentClicked()
        assertEquals(Output.Different(peer), outputs.last())
        assertEquals(listOf(peer.id), unverified)

        forgotten = false
        asked.value = request(3, null)
        confirm().onDifferentClicked()
        assertEquals(Output.Different(peer, markStays = true), outputs.last())
    }

    @Test
    fun aRequestThatIsOverTakesTheQuestionAway() {
        confirm()

        asked.value = null

        assertEquals(listOf<Output>(Output.Gone), outputs)
    }

    @Test
    fun theStartOfTheFingerprintIsTheIdOfThePeer() {
        assertEquals(listOf("7C41", "E0B2"), sam.toVerify().fingerprintStart)
        assertEquals(listOf("00FF", "0000"), PeerId(0x00FF000000000001).toVerify().fingerprintStart)
        assertEquals(listOf("FFFF", "FFFF"), PeerId(-1).toVerify().fingerprintStart)
    }
}
