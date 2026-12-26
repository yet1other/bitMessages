package com.yet1other.bit.feature.tab.settings.dialog.qr

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.essenty.lifecycle.Lifecycle
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.essenty.lifecycle.stop
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.device.AppPresence
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.verify.CheckCode
import com.yet1other.bit.domain.verify.MyCode
import com.yet1other.bit.domain.verify.VerifyRequest
import com.yet1other.bit.feature.block.BlockPeerComponent
import com.yet1other.bit.feature.block.PreviewBlockPeerComponent
import com.yet1other.bit.feature.tab.settings.FakeVerified
import com.yet1other.bit.feature.tab.settings.dialog.qr.MyQrCodeComponent.Outcome
import com.yet1other.bit.feature.tab.settings.dialog.qr.store.MyQrCodeStoreFactory
import com.yet1other.bit.feature.verify.ConfirmCodeComponent
import com.yet1other.bit.feature.verify.PreviewConfirmCodeComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class MyQrCodeComponentTest {

    private val verification = FakeVerified()
    private val onScreen = MutableStateFlow(true)
    private val presence = object : AppPresence {
        override val onScreen = this@MyQrCodeComponentTest.onScreen
    }
    private val identity = MutableValue(MyQrCodeComponent.Identity("Ruslan", "R", avatar = null, fingerprint = "3F2A 9C1E"))
    private val lifecycle = LifecycleRegistry()
    private val sam = PreviewConfirmCodeComponent.SAM
    private var markStays = false
    private val asked = mutableListOf<Pair<PeerId, String?>>()
    private var blockEnds: BlockPeerComponent.Output = BlockPeerComponent.Output.Blocked

    @BeforeTest
    fun setUp() {
        isAssertOnMainThreadEnabled = false
        Dispatchers.setMain(UnconfinedTestDispatcher())
        lifecycle.resume()
    }

    @AfterTest
    fun tearDown() {
        if (lifecycle.state != Lifecycle.State.DESTROYED) lifecycle.destroy()
        Dispatchers.resetMain()
        isAssertOnMainThreadEnabled = true
    }

    private fun dialog(): MyQrCodeComponent = DefaultMyQrCodeComponentFactory(
        MyQrCodeStoreFactory(DefaultStoreFactory(), verification, presence),
        ConfirmCodeComponent.Factory { _, _, onOutput ->
            PreviewConfirmCodeComponent { onOutput(if (it is ConfirmCodeComponent.Output.Different) it.copy(markStays = markStays) else it) }
        },
        BlockPeerComponent.Factory { _, peer, nickname, onOutput ->
            asked += peer to nickname
            PreviewBlockPeerComponent { onOutput(blockEnds) }
        },
        verification,
    )(DefaultComponentContext(lifecycle), identity) {}

    @Test
    fun theCodeIsThereOnlyWhileSomebodyCanSeeItAndTheNameFollows() = runTest(UnconfinedTestDispatcher()) {
        val dialog = dialog()
        assertNull(dialog.model.value.qrText)
        verification.codes.emit(MyCode("BM1:1", listOf("3F2A")))
        assertEquals("BM1:1", dialog.model.value.qrText)

        onScreen.value = false
        assertNull(dialog.model.value.qrText)
        assertEquals(0, verification.showing)
        onScreen.value = true
        assertEquals(1, verification.showing)

        identity.value = identity.value.copy(nickname = "Rus")
        assertEquals("Rus", dialog.model.value.identity.nickname)

        lifecycle.destroy()
        assertEquals(0, verification.showing)
    }

    @Test
    fun anAnswerTakesThePlaceOfTheCodeAndTheCodeComesBackNew() = runTest(UnconfinedTestDispatcher()) {
        val dialog = dialog()
        verification.codes.emit(MyCode("BM1:1", listOf("3F2A")))

        verification.request.value = VerifyRequest(1, sam, listOf("7C41", "E0B2"), CheckCode(PreviewConfirmCodeComponent.CHECK_CODE))
        assertIs<MyQrCodeComponent.Dialog.ConfirmCode>(dialog.dialogSlot.value.child?.instance).component.onDifferentClicked()

        assertNull(dialog.dialogSlot.value.child)
        assertEquals(Outcome(Outcome.Kind.Different, sam.id, sam.name), dialog.model.value.outcome)
        assertEquals(0, verification.showing)

        dialog.onShowCodeClicked()
        assertNull(dialog.model.value.outcome)
        assertNull(dialog.model.value.qrText)
        assertEquals(1, verification.showing)
    }

    private fun MyQrCodeComponent.answerDifferent() {
        verification.request.value = VerifyRequest(1, sam, listOf("7C41", "E0B2"), CheckCode(PreviewConfirmCodeComponent.CHECK_CODE))
        assertIs<MyQrCodeComponent.Dialog.ConfirmCode>(dialogSlot.value.child?.instance).component.onDifferentClicked()
    }

    @Test
    fun afterDifferentCodesTheyCanBeBlocked() = runTest(UnconfinedTestDispatcher()) {
        val dialog = dialog()
        dialog.onBlockClicked()
        assertNull(dialog.blockSlot.value.child)
        dialog.answerDifferent()

        blockEnds = BlockPeerComponent.Output.NotSaved
        dialog.onBlockClicked()
        dialog.blockSlot.value.child!!.instance.onBlockClicked()
        assertNull(dialog.blockSlot.value.child)
        assertEquals(Outcome(Outcome.Kind.Different, sam.id, sam.name, blockNotSaved = true), dialog.model.value.outcome)

        blockEnds = BlockPeerComponent.Output.Blocked
        dialog.onBlockClicked()
        dialog.blockSlot.value.child!!.instance.onBlockClicked()
        assertEquals(Outcome.Kind.Blocked, dialog.model.value.outcome?.kind)
        assertEquals(false, dialog.model.value.outcome?.canBlock)
        assertEquals(listOf(sam.id to sam.nickname, sam.id to sam.nickname), asked)
    }

    @Test
    fun anEarlierMarkThatStaysIsNamedAndTheyCanBeBlockedToo() = runTest(UnconfinedTestDispatcher()) {
        markStays = true
        val dialog = dialog()
        dialog.answerDifferent()

        assertEquals(Outcome.Kind.DifferentMarkStays, dialog.model.value.outcome?.kind)
        assertEquals(true, dialog.model.value.outcome?.canBlock)
    }

    @Test
    fun behindAnotherTabThereIsNoCodeAndNoQuestion() = runTest(UnconfinedTestDispatcher()) {
        val dialog = dialog()
        verification.codes.emit(MyCode("BM1:1", listOf("3F2A")))

        lifecycle.stop()
        assertEquals(0, verification.showing)
        assertNull(dialog.model.value.qrText)
        verification.request.value = VerifyRequest(1, sam, listOf("7C41", "E0B2"), CheckCode(PreviewConfirmCodeComponent.CHECK_CODE))
        assertNull(dialog.dialogSlot.value.child)

        lifecycle.resume()
        assertEquals(1, verification.showing)
    }
}
