package com.yet1other.bit.feature.tab.settings.dialog.qr

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.essenty.lifecycle.Lifecycle
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yet1other.bit.domain.device.AppPresence
import com.yet1other.bit.domain.verify.CheckCode
import com.yet1other.bit.domain.verify.MyCode
import com.yet1other.bit.domain.verify.VerifyRequest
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
        ConfirmCodeComponent.Factory { _, _, onOutput -> PreviewConfirmCodeComponent(onOutput) },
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
        val sam = PreviewConfirmCodeComponent.SAM
        val dialog = dialog()
        verification.codes.emit(MyCode("BM1:1", listOf("3F2A")))

        verification.request.value = VerifyRequest(1, sam, listOf("7C41", "E0B2"), CheckCode(PreviewConfirmCodeComponent.CHECK_CODE))
        assertIs<MyQrCodeComponent.Dialog.ConfirmCode>(dialog.dialogSlot.value.child?.instance).component.onDifferentClicked()

        assertNull(dialog.dialogSlot.value.child)
        assertEquals(Outcome(Outcome.Kind.Different, sam.name), dialog.model.value.outcome)
        assertEquals(0, verification.showing)

        dialog.onShowCodeClicked()
        assertNull(dialog.model.value.outcome)
        assertNull(dialog.model.value.qrText)
        assertEquals(1, verification.showing)
    }
}
