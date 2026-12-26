package com.yet1other.bit.ui.screens.profile.page.verify

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import com.arkivanov.decompose.Child
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.value.MutableValue
import com.yet1other.bit.domain.peer.PeerName
import com.yet1other.bit.feature.profile.page.verify.PreviewVerifyComponent
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Camera
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.CameraAccess
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Dialog
import com.yet1other.bit.feature.profile.page.verify.VerifyComponent.Step
import com.yet1other.bit.feature.verify.ConfirmCodeComponent
import com.yet1other.bit.feature.verify.PersonToVerify
import com.yet1other.bit.resources.AppTheme
import com.yet1other.bit.ui.common.CameraPermission
import dev.brewkits.grant.AppGrant
import dev.brewkits.grant.GrantStatus
import dev.brewkits.grant.testing.MultiGrantFakeManager
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class VerifyContentTest {

    private class Question(name: String, ready: Boolean = true) : ConfirmCodeComponent {
        var answers = 0
        override val model = MutableValue(
            ConfirmCodeComponent.Model(PersonToVerify(PeerName(name, "7C41"), null, listOf("7C41", "E0B2")), listOf("A7F3", "09C2"), ready),
        )
        override fun onMatchClicked() { answers++ }
        override fun onDifferentClicked() { answers++ }
    }

    private class Page(step: Step, private val page: VerifyComponent = PreviewVerifyComponent(step)) : VerifyComponent by page {
        override val dialogSlot = MutableValue(ChildSlot<Any, Dialog>())

        fun ask(question: ConfirmCodeComponent) {
            dialogSlot.value = ChildSlot(Child.Created(question, Dialog.ConfirmCode(question)))
        }
    }

    @Test
    fun aFingerThatIsDownOnTheQuestionOfSamDoesNotAnswerForEve() = runComposeUiTest {
        val page = Page(PreviewVerifyComponent.MY_CODE)
        val sam = Question("Sam")
        val eve = Question("Eve")
        page.ask(sam)
        setContent { AppTheme(darkTheme = false) { VerifyContent(page) } }
        onNodeWithText("Codes match").performTouchInput { down(center) }

        page.ask(eve)
        onNodeWithText("Eve\u2069 scanned your code.", substring = true).assertExists()
        // In the same window this lets go on Eve's button; hers is a new one, which knows of no finger and throws.
        runCatching { onNodeWithText("Codes match").performTouchInput { up() } }
        waitForIdle()

        assertEquals(0, sam.answers + eve.answers)
    }

    @Test
    fun theButtonsAnswerTheQuestionThatIsShown() = runComposeUiTest {
        val page = Page(PreviewVerifyComponent.MY_CODE)
        val sam = Question("Sam")
        val eve = Question("Eve")
        page.ask(sam)
        setContent { AppTheme(darkTheme = false) { VerifyContent(page) } }
        waitForIdle()
        page.ask(eve)

        onNodeWithText("Codes match").performClick()

        assertEquals(listOf(0, 1), listOf(sam.answers, eve.answers))
    }

    @Test
    fun aQuestionThatIsNotReadyHasNoButtons() = runComposeUiTest {
        val page = Page(PreviewVerifyComponent.MY_CODE)
        page.ask(Question("Sam", ready = false))
        setContent { AppTheme(darkTheme = false) { VerifyContent(page) } }

        onNodeWithText("Codes match").assertIsNotEnabled()
        onNodeWithText("Codes are different").assertIsNotEnabled()
    }

    @Test
    fun theSafetyNumberIsOfferedInEveryStateOfTheCamera() {
        for (camera in Camera.entries - Camera.Allowed) runComposeUiTest {
            setContent { AppTheme(darkTheme = false) { VerifyContent(Page(Step.Scan(camera))) } }
            onNodeWithText("Compare safety number instead").assertExists()
        }
    }

    @Test
    fun aNewProcessAsksAgainWhenTheSystemTookTheCameraBack() = runComposeUiTest {
        val grants = MultiGrantFakeManager()
        grants.setRequestResult(AppGrant.CAMERA, GrantStatus.GRANTED)
        var shown by mutableStateOf(true)
        var registry = SaveableStateRegistry(null) { true }
        val seen = mutableListOf<CameraAccess>()
        setContent {
            if (shown) {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    CameraAccessEffect(CameraPermission(grants, hasCamera = true), scanning = true) { seen += it }
                }
            }
        }
        waitForIdle()
        assertEquals(1, grants.requestCount)

        // A rotation: allowed as before.
        fun newOne() {
            registry = SaveableStateRegistry(registry.performSave()) { true }
            shown = false
            waitForIdle()
            shown = true
        }
        newOne()
        waitForIdle()
        assertEquals(1, grants.requestCount)

        // "Only this time", then a new process.
        grants.setStatus(AppGrant.CAMERA, GrantStatus.NOT_DETERMINED)
        grants.setRequestResult(AppGrant.CAMERA, GrantStatus.DENIED)
        newOne()
        waitForIdle()
        assertEquals(2, grants.requestCount)
        assertEquals(CameraAccess.Refused, seen.last())

        // A refusal is not asked about again by itself.
        grants.setStatus(AppGrant.CAMERA, GrantStatus.DENIED)
        newOne()
        waitForIdle()
        assertEquals(2, grants.requestCount)
    }
}
