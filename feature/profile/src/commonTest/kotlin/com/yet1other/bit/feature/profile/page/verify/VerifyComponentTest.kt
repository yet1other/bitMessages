package com.yet1other.bit.feature.profile.page.verify

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.essenty.lifecycle.stop
import com.arkivanov.essenty.statekeeper.StateKeeperDispatcher
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.device.AppPresence
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerRepository
import com.yet1other.bit.domain.verify.CheckCode
import com.yet1other.bit.domain.verify.MyCode
import com.yet1other.bit.domain.verify.SafetyNumber
import com.yet1other.bit.domain.verify.ScanStep
import com.yet1other.bit.domain.verify.VerifyRequest
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Camera
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.CameraAccess
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Method
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Output
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.SafetyNumberState
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Step
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyAction
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.VerifyResult
import com.yet1other.bit.feature.profile.page.verify.store.VerifyStoreFactory
import com.yet1other.bit.feature.verify.ConfirmCodeComponent
import com.yet1other.bit.feature.verify.PreviewConfirmCodeComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class VerifyComponentTest {

    private val verification = FakeVerification()
    private val sam = MutableStateFlow(person(0x7C41_E0B2_0000_0001, "Sam"))
    private val nino = person(0x1B09_0000_0000_0002, "Nino")
    private val peers = object : PeerRepository {
        override fun peer(id: PeerId): Flow<Peer> = sam
        override fun peers(ids: Set<PeerId>): Flow<Map<PeerId, Peer>> = emptyFlow()
    }
    private val onScreen = MutableStateFlow(true)
    private val presence = object : AppPresence {
        override val onScreen = this@VerifyComponentTest.onScreen
    }
    private var lifecycle = LifecycleRegistry()
    private val outputs = mutableListOf<Output>()

    /** The question itself is tested in feature:verify. */
    private var questions = 0
    private val confirm = ConfirmCodeComponent.Factory { _, _, onOutput ->
        questions++
        PreviewConfirmCodeComponent { output ->
            onOutput(
                when (output) {
                    is ConfirmCodeComponent.Output.Matched -> output.copy(peer = asker)
                    is ConfirmCodeComponent.Output.Different -> output.copy(peer = asker, markStays = markStays)
                    else -> output
                },
            )
        }
    }
    private var asker = sam.value
    private var markStays = false

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(UnconfinedTestDispatcher())
        lifecycle.resume()
    }

    @AfterTest
    fun tearDown() {
        if (lifecycle.state != com.arkivanov.essenty.lifecycle.Lifecycle.State.DESTROYED) lifecycle.destroy()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    private fun person(id: Long, name: String) = Peer(
        PeerId(id), name, Avatar.Shape(index = 3, color = 9),
        verified = false, favorite = false, blocked = false, lastSeen = null, known = true,
    )

    private fun page(state: StateKeeperDispatcher = StateKeeperDispatcher()): VerifyComponent =
        DefaultVerifyComponentFactory(VerifyStoreFactory(DefaultStoreFactory(), peers, verification, presence), confirm, verification)(
            DefaultComponentContext(lifecycle, stateKeeper = state),
            sam.value.id,
        ) { outputs += it }

    private fun scanner(): VerifyComponent = page().also { it.onCameraChanged(CameraAccess.Allowed) }

    private val VerifyComponent.step get() = model.value.step
    private val VerifyComponent.result get() = (step as? Step.Result)?.result

    private fun request(id: Long, peer: Peer = sam.value) = VerifyRequest(id, peer, List(8) { "7C41" }, CheckCode(listOf("A7F3", "09C2")))

    private fun test(block: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher(), testBody = block)

    @Test
    fun aScanPassesTheTextAsItIsAndWaitsWithTheCheckCode() = test {
        val page = scanner()
        assertEquals(Step.Scan(Camera.Allowed), page.step)

        page.onCodeScanned(" BM1:X\n")
        // Computed for up to a second.
        assertEquals(Step.Waiting(null), page.step)
        page.onCodeScanned("BM1:Y")
        assertEquals(listOf<Pair<String, PeerId?>>(" BM1:X\n" to sam.value.id), verification.scanned)

        verification.steps.emit(ScanStep.Waiting(sam.value, CheckCode(listOf("A7F3", "09C2"))))
        assertEquals(Step.Waiting(listOf("A7F3", "09C2")), page.step)
        assertEquals(listOf(VerifyAction.Cancel), page.model.value.actions)

        verification.steps.emit(ScanStep.Verified(sam.value))
        assertEquals(VerifyResult.VerifiedEachOther, page.result)
        assertEquals(listOf(VerifyAction.Done, VerifyAction.MessagePeer), page.model.value.actions)
        assertEquals(0, verification.waiting)
    }

    @Test
    fun everyEndOfAScanHasItsResultAndTryAgainScans() = test {
        val ends = mapOf(
            ScanStep.SawDifferentCode(sam.value) to VerifyResult.TheySawDifferentCode,
            ScanStep.OtherPerson(nino) to VerifyResult.OtherPerson,
            ScanStep.Failed.NotACode to VerifyResult.NotACode,
            ScanStep.Failed.Yours to VerifyResult.Yours,
            ScanStep.Failed.NotNear to VerifyResult.NotNear,
            ScanStep.Failed.TooOld to VerifyResult.TooOld,
            ScanStep.Failed.NoAnswer to VerifyResult.NoAnswer,
            ScanStep.Failed.NotStored to VerifyResult.NotStored,
            ScanStep.Failed.Blocked to VerifyResult.Blocked,
        )
        val page = scanner()

        ends.forEach { (end, result) ->
            page.onMethodSelected(Method.ScanCode)
            page.onCodeScanned("BM1:X")
            verification.steps.emit(end)

            assertEquals(result, page.result)
            assertEquals("Nino".takeIf { result == VerifyResult.OtherPerson }, (page.step as Step.Result).other?.nickname)
            assertEquals(result == VerifyResult.OtherPerson, (page.step as Step.Result).withCodes)
            assertEquals("Sam", page.model.value.peer.name.nickname)
            if (result != VerifyResult.Blocked) {
                page.onActionClicked(VerifyAction.TryAgain)
                assertEquals(Step.Scan(Camera.Allowed), page.step)
            }
        }
    }

    @Test
    fun leavingThePageEndsTheWaitAndALateAnswerChangesNothing() = test {
        val page = scanner()
        page.onCodeScanned("BM1:X")
        assertEquals(1, verification.waiting)

        page.onActionClicked(VerifyAction.Cancel)
        assertEquals(listOf<Output>(Output.Closed), outputs)
        lifecycle.destroy()

        assertEquals(0, verification.waiting)
        verification.steps.emit(ScanStep.Verified(sam.value))
        assertEquals(Step.Waiting(null), page.step)
    }

    @Test
    fun theOwnCodeIsThereOnlyWhileSomebodyCanSeeIt() = test {
        val page = scanner()
        assertEquals(0, verification.showing)

        page.onMethodSelected(Method.MyCode)
        assertEquals(Step.MyCode(null), page.step)
        verification.codes.emit(MyCode("BM1:1", listOf("3F2A")))
        assertEquals(Step.MyCode(VerifyComponent.ShownCode("BM1:1", listOf("3F2A"))), page.step)

        onScreen.value = false
        assertEquals(0, verification.showing)
        assertEquals(Step.MyCode(null), page.step)
        onScreen.value = true
        assertEquals(1, verification.showing)

        verification.codes.emit(MyCode("BM1:2", listOf("3F2A")))
        page.onMethodSelected(Method.ScanCode)
        assertEquals(0, verification.showing)
        page.onMethodSelected(Method.MyCode)
        assertEquals(Step.MyCode(null), page.step)
    }

    @Test
    fun aQuestionComesOverTheScannerAndTheScannerIsQuietUnderIt() = test {
        val page = scanner()

        verification.asked.value = request(1)
        val question = assertNotNull(page.dialogSlot.value.child?.instance as? VerifyComponent.Dialog.ConfirmCode)
        page.onCodeScanned("BM1:X")
        assertEquals(Step.Scan(Camera.Allowed), page.step)

        // The same one with the name that arrived meanwhile.
        verification.asked.value = request(1)
        assertEquals(1, questions)

        question.component.onMatchClicked()
        assertNull(page.dialogSlot.value.child)
        assertEquals(VerifyResult.VerifiedEachOther, page.result)
    }

    @Test
    fun aQuestionOfSomebodyElseGivesAResultAboutThem() = test {
        asker = nino
        val page = scanner()

        verification.asked.value = request(1, nino)
        (page.dialogSlot.value.child?.instance as VerifyComponent.Dialog.ConfirmCode).component.onMatchClicked()
        assertEquals("Nino", page.model.value.peer.name.nickname)
        assertEquals(true, (page.step as Step.Result).withCodes)
        assertEquals(listOf(VerifyAction.Done), page.model.value.actions)

        verification.asked.value = request(2, nino)
        (page.dialogSlot.value.child?.instance as VerifyComponent.Dialog.ConfirmCode).component.onDifferentClicked()
        assertEquals(VerifyResult.CodesDifferent, page.result)
        page.onActionClicked(VerifyAction.BlockPeer)
        assertEquals(listOf<Output>(Output.Block(nino.id, "Nino")), outputs)
    }

    @Test
    fun theSafetyNumberVerifiesOnlyWhenItIsStored() = test {
        val page = scanner()
        var said = 0
        backgroundScope.launch { page.notSaved.collect { said++ } }
        page.onCompareClicked()
        assertEquals(Step.Compare(SafetyNumberState.Loading), page.step)
        page.onActionClicked(VerifyAction.TheyMatch)
        assertEquals(emptyList(), verification.confirmed)

        verification.number.emit(null)
        assertEquals(Step.Compare(SafetyNumberState.NoKeys), page.step)
        assertEquals(emptyList(), page.model.value.actions)

        verification.number.emit(SafetyNumber(List(12) { "12345" }))
        verification.stored = false
        page.onActionClicked(VerifyAction.TheyMatch)
        assertEquals(1, said)
        assertEquals(Step.Compare(SafetyNumberState.Ready(List(12) { "12345" })), page.step)

        verification.stored = true
        page.onActionClicked(VerifyAction.TheyMatch)
        assertEquals(VerifyResult.YouVerified, page.result)
        assertEquals(listOf(sam.value.id, sam.value.id), verification.confirmed)
    }

    @Test
    fun numbersThatDifferVerifyNobodyAndOfferABlock() = test {
        val page = scanner()
        page.onCompareClicked()
        verification.number.emit(SafetyNumber(List(12) { "12345" }))

        page.onActionClicked(VerifyAction.TheyDoNotMatch)
        assertEquals(VerifyResult.Mismatch, page.result)
        assertEquals(emptyList(), verification.confirmed)

        page.onActionClicked(VerifyAction.BlockPeer)
        assertEquals(listOf<Output>(Output.Block(sam.value.id, "Sam")), outputs)
    }

    @Test
    fun theCameraCanBeRefusedAndGivenLater() = test {
        val page = page()
        assertEquals(Step.Scan(Camera.Asking), page.step)

        page.onCameraChanged(CameraAccess.Refused)
        assertEquals(Step.Scan(Camera.Refused), page.step)
        page.onCameraChanged(CameraAccess.Allowed)
        assertEquals(Step.Scan(Camera.Allowed), page.step)
    }

    @Test
    fun withoutACameraThePageOpensOnTheOwnCode() = test {
        val page = page()

        page.onCameraChanged(CameraAccess.Missing)
        assertEquals(Step.MyCode(null), page.step)
        assertEquals(false, page.model.value.canScan)
        assertEquals(1, verification.showing)
    }

    @Test
    fun withoutACameraTheSafetyNumberIsStillThere() = test {
        val page = page()
        page.onCameraChanged(CameraAccess.Missing)

        page.onCompareClicked()
        assertEquals(Step.Compare(SafetyNumberState.Loading), page.step)
        assertEquals(0, verification.showing)
    }

    @Test
    fun aCameraThatDoesNotOpenSaysSoAndCanBeTriedAgain() = test {
        val page = scanner()
        page.onCameraChanged(CameraAccess.Failed)
        assertEquals(Step.Scan(Camera.Failed), page.step)
        assertEquals(true, page.model.value.canScan)

        page.onCameraChanged(CameraAccess.Allowed)
        assertEquals(Step.Scan(Camera.Allowed), page.step)
    }

    @Test
    fun behindAnotherTabThereIsNoCodeAndNoQuestion() = test {
        val page = scanner()
        page.onMethodSelected(Method.MyCode)
        verification.codes.emit(MyCode("BM1:1", listOf("3F2A")))

        lifecycle.stop()
        assertEquals(0, verification.showing)
        assertEquals(Step.MyCode(null), page.step)
        verification.asked.value = request(1)
        assertNull(page.dialogSlot.value.child)

        lifecycle.resume()
        assertEquals(1, verification.showing)
        assertEquals(Step.MyCode(null), page.step)
        assertNotNull(page.dialogSlot.value.child)
    }

    @Test
    fun differentCodesSayWhenAnEarlierMarkStays() = test {
        markStays = true
        val page = scanner()
        verification.asked.value = request(1)
        (page.dialogSlot.value.child?.instance as VerifyComponent.Dialog.ConfirmCode).component.onDifferentClicked()

        assertEquals(Step.Result(VerifyResult.CodesDifferent, markStays = true), page.step)
        assertEquals(true, VerifyAction.BlockPeer in page.model.value.actions)
    }

    @Test
    fun aBlockWhileThePageIsOpenEndsIt() = test {
        val page = scanner()
        page.onCodeScanned("BM1:X")

        sam.value = sam.value.copy(blocked = true)

        assertEquals(VerifyResult.Blocked, page.result)
        assertEquals(listOf(VerifyAction.Done), page.model.value.actions)
        assertEquals(0, verification.waiting)
    }

    @Test
    fun aNewProcessStartsAtTheBeginning() = test {
        val state = StateKeeperDispatcher()
        val page = page(state)
        page.onMethodSelected(Method.MyCode)
        verification.codes.emit(MyCode("BM1:1", listOf("3F2A")))
        verification.asked.value = request(1)
        val saved = state.save()
        lifecycle.destroy()
        verification.asked.value = null
        lifecycle = LifecycleRegistry().apply { resume() }

        val restored = page(StateKeeperDispatcher(saved))

        assertEquals(Step.Scan(Camera.Asking), restored.step)
        assertNull(restored.dialogSlot.value.child)
        assertEquals(0, verification.showing)
    }
}
