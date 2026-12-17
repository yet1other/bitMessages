package com.yet1other.bit.feature.root.launch

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.router.slot.ChildSlot
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.lifecycle.Lifecycle
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.resume
import com.arkivanov.essenty.statekeeper.SerializableContainer
import com.arkivanov.essenty.statekeeper.StateKeeperDispatcher
import com.yet1other.bit.domain.settings.Appearance
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.domain.wipe.WipeStep
import com.yet1other.bit.feature.root.RootComponent
import com.yet1other.bit.feature.root.launch.LaunchComponent.Child
import com.yet1other.bit.feature.root.launch.LaunchComponent.Start
import com.yet1other.bit.feature.wipe.PreviewWipeComponent
import com.yet1other.bit.feature.wipe.WipeComponent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

class LaunchComponentTest {

    private val lifecycle = LifecycleRegistry().apply { resume() }
    private val roots = mutableListOf<FakeRoot>()
    private var wipesMade = 0

    private val rootFactory = RootComponent.Factory { context -> FakeRoot(context).also { roots += it } }
    private val wipeFactory = WipeComponent.Factory { _, _ -> wipesMade++; PreviewWipeComponent() }

    private val wipeState = MutableStateFlow<WipeState>(WipeState.Idle)

    private fun ready(restoresState: Boolean = true) = Start.Ready(rootFactory, wipeState, restoresState)

    private fun launch(start: Start) = launchComponent(DefaultComponentContext(lifecycle), start)

    @Test
    fun aReadyLaunchShowsTheAppAndTheShortcutOpensC11OverIt() {
        val launch = launch(ready())

        val main = assertIs<Child.Main>(launch.stack.value.active.instance)
        assertSame(roots.single(), main.root)
        launch.openWipe()
        assertEquals(1, roots.single().wipesOpened)
    }

    @Test
    fun aWipeThatFailedAgainAtLaunchShowsOnlyC11AndMakesNoRoot() {
        val launch = launch(Start.WipeUnfinished(wipeFactory))

        assertIs<Child.WipeUnfinished>(launch.stack.value.active.instance)
        assertEquals(1, launch.stack.value.items.size)
        assertEquals(1, wipesMade)
        launch.openWipe()
        assertTrue(roots.isEmpty(), "no root, so nothing reaches the graph")
    }

    @Test
    fun aNewerDatabaseShowsOnlyItsScreen() {
        val launch = launch(Start.DatabaseNewer)

        assertEquals(Child.DatabaseNewer, launch.stack.value.active.instance)
        assertTrue(roots.isEmpty())
        assertEquals(0, wipesMade)
    }

    @Test
    fun aFinishedRetryShowsANewRootInPlaceOfC11() {
        val launch = launch(Start.WipeUnfinished(wipeFactory))

        launch.showApp(ready())

        assertSame(roots.single(), assertIs<Child.Main>(launch.stack.value.active.instance).root)
        assertEquals(1, launch.stack.value.items.size, "no way back to C11")
    }

    @Test
    fun aWipeOnApplePlatformsDestroysTheOldRootAndShowsANewOne() {
        val launch = launch(ready())
        val old = roots.single()

        launch.showApp(ready())

        val new = assertIs<Child.Main>(launch.stack.value.active.instance).root
        assertNotSame<RootComponent>(old, new)
        assertEquals(Lifecycle.State.DESTROYED, old.lifecycle.state)
        assertEquals(1, launch.stack.value.items.size)
    }

    /** One process: restored with [saved], runs [block], then the system saves. Through JSON, as on iOS. */
    private fun process(saved: String?, start: Start, block: (LaunchComponent) -> Unit = {}): String {
        val keeper = StateKeeperDispatcher(saved?.let { Json.decodeFromString(SerializableContainer.serializer(), it) })
        block(launchComponent(DefaultComponentContext(LifecycleRegistry().apply { resume() }, keeper), start))
        return Json.encodeToString(SerializableContainer.serializer(), keeper.save())
    }

    /** What the system holds after a process that saved nothing of the tree. */
    private val nothingSaved = process(null, Start.DatabaseNewer)

    private fun savedApp(screens: String): String = process(null, ready()) { roots.last().screens = screens }

    @Test
    fun aNormalLaunchRestoresTheAppAgainAndAgain() {
        val first = savedApp("chat with Ann")
        val second = process(first, ready())
        assertEquals("chat with Ann", roots.last().screens)
        process(second, ready())
        assertEquals("chat with Ann", roots.last().screens)
    }

    @Test
    fun aWipeFinishedFromTheFailedScreenLeavesNothingOfTheOldState() {
        val old = savedApp("old")
        val after = process(old, Start.WipeUnfinished(wipeFactory)) { it.showApp(ready()) }
        assertNull(roots.last().screens, "the new root starts with no saved state")

        process(after, ready())

        assertNull(roots.last().screens, "nor does the next launch bring the old screens back")
    }

    @Test
    fun afterAWipeFromTheFailedScreenTheNewAppIsSavedAndRestored() {
        val after = process(savedApp("old"), Start.WipeUnfinished(wipeFactory)) {
            it.showApp(ready())
            roots.last().screens = "new"
        }

        process(after, ready())

        assertEquals("new", roots.last().screens)
    }

    @Test
    fun aLaterFailedResumeRestoresNoConfigurationThatNeedsAGraph() {
        val after = process(savedApp("old"), Start.WipeUnfinished(wipeFactory)) { it.showApp(ready()) }
        val next = process(after, ready())

        for (saved in listOf(after, next)) {
            process(saved, Start.WipeUnfinished(wipeFactory)) {
                assertIs<Child.WipeUnfinished>(it.stack.value.active.instance)
            }
            process(saved, Start.DatabaseNewer) { assertEquals(Child.DatabaseNewer, it.stack.value.active.instance) }
        }
    }

    @Test
    fun aLaunchWithoutAGraphDropsTheOldStateAndSavesNone() {
        val old = savedApp("old")

        assertEquals(nothingSaved, process(old, Start.WipeUnfinished(wipeFactory)))
        assertEquals(nothingSaved, process(old, Start.DatabaseNewer))
    }

    @Test
    fun aLaunchThatFinishedTheWipeDropsTheOldStateAndSavesItsOwn() {
        val after = process(savedApp("old"), ready(restoresState = false)) {
            assertNull(roots.last().screens)
            roots.last().screens = "new"
        }

        process(after, ready())

        assertEquals("new", roots.last().screens)
    }

    @Test
    fun aWipeOfARunningAppSavesOnlyTheNewRoot() {
        val after = process(savedApp("old"), ready()) {
            it.showApp(ready())
            assertNull(roots.last().screens)
            roots.last().screens = "new"
        }

        process(after, ready())

        assertEquals("new", roots.last().screens)
    }

    @Test
    fun nothingIsSavedWhileAWipeRunsOrAfterItFailed() {
        val old = savedApp("old")

        for (state in listOf(WipeState.Erasing(WipeStep.Keys), WipeState.Failed(WipeStep.Files), WipeState.Done)) {
            wipeState.value = WipeState.Idle
            assertEquals(nothingSaved, process(old, ready()) { wipeState.value = state }, "$state")
        }
    }

    private class FakeRoot(context: ComponentContext) : RootComponent, ComponentContext by context {
        var wipesOpened = 0

        /** Stands for the navigation below the root: restored, and saved with it. */
        var screens: String? = stateKeeper.consume("screens", String.serializer())

        init {
            stateKeeper.register("screens", String.serializer()) { screens }
        }

        override val stack: Value<ChildStack<*, RootComponent.Child>> =
            MutableValue(ChildStack(configuration = Unit, instance = RootComponent.Child.Waiting(blocked = false)))
        override val theme: Value<ThemeMode> = MutableValue(ThemeMode.System)
        override val appearance: Value<Appearance> = MutableValue(Appearance())
        override val wipeSlot: Value<ChildSlot<*, WipeComponent>> = MutableValue(ChildSlot<Unit, WipeComponent>())
        override fun onBackClicked() = Unit
        override fun openWipe() {
            wipesOpened++
        }
    }
}
