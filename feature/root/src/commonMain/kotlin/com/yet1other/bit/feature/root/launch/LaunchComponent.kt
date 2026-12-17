package com.yet1other.bit.feature.root.launch

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.backhandler.BackHandlerOwner
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.feature.root.RootComponent
import com.yet1other.bit.feature.wipe.WipeComponent
import kotlinx.coroutines.flow.StateFlow

/**
 * The top of the component tree (architecture §7.5). The launch decides its [Start] once, before anything touches the
 * database; the stack then holds one screen: the app ([Child.Main]), C11 alone when an unfinished wipe failed again
 * at launch ([Child.WipeUnfinished]), or the screen that says the database was saved by a newer build
 * ([Child.DatabaseNewer]). The [RootComponent] comes from the app graph and is made only for [Child.Main], so without
 * [Start.Ready] nothing in the tree can reach the graph, the database or the radio.
 *
 * Saved state never outlives its identity: the tree is saved only over a graph with no wipe running, and restored only
 * when [Start.Ready.restoresState] says so. Any other launch drops what the system kept.
 *
 * The platform entry points (MainActivity, AppRoot) make this one component and render it; they choose no screen.
 */
interface LaunchComponent : BackHandlerOwner {
    val stack: Value<ChildStack<*, Child>>

    /** The Android app shortcut and the iOS quick action: C11 over the app. The other screens have none to open. */
    fun openWipe()

    /**
     * Apple platforms, after a wipe that finished: there is no process restart, so a new root over the new
     * graph takes the place of whatever was shown, on C1 with nothing of the old root kept. From here on the new
     * root's state is the one that is saved.
     */
    fun showApp(app: Start.Ready)

    sealed class Child {
        class Main(val root: RootComponent) : Child()

        /** "Wipe did not finish", which cannot be left: a hold that finishes the wipe leads on as any wipe does. */
        class WipeUnfinished(val wipe: WipeComponent) : Child()

        data object DatabaseNewer : Child()
    }

    /** What the launch found, decided before anything touches the database. */
    sealed interface Start {
        /**
         * [wipe] is the state of the graph's wipe service: while it is not Idle nothing is saved. [restoresState] is
         * false when the launch finished a wipe first: what the system saved is then from the wiped identity.
         */
        class Ready(
            val root: RootComponent.Factory,
            val wipe: StateFlow<WipeState>,
            val restoresState: Boolean = true,
        ) : Start

        /** The wipe service only: no graph exists. */
        class WipeUnfinished(val wipe: WipeComponent.Factory) : Start

        data object DatabaseNewer : Start
    }
}

/** Made by the platform before any app graph exists, so not through Metro. Main thread. */
fun launchComponent(componentContext: ComponentContext, start: LaunchComponent.Start): LaunchComponent =
    DefaultLaunchComponent(componentContext, start)
