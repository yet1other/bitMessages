package com.yet1other.bit

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import com.arkivanov.decompose.extensions.compose.stack.animation.predictiveback.PredictiveBackGestureOverlay
import com.arkivanov.essenty.lifecycle.ApplicationLifecycle
import com.yet1other.bit.background.IosBackgroundTime
import com.yet1other.bit.background.deliverInBackground
import com.yet1other.bit.files.followOpenFiles
import com.yet1other.bit.notifications.MessageActions
import com.yet1other.bit.notifications.NativeMessageNotifications
import com.yet1other.bit.notifications.answer
import com.yet1other.bit.notifications.inFront
import com.yet1other.bit.notifications.notifyAboutMessages
import com.yet1other.bit.permissions.nativeBluetoothAccess
import com.yet1other.bit.permissions.nativeNotificationAccess
import com.yet1other.bit.ui.common.AppNotificationTexts
import com.yet1other.bit.ui.common.SystemScreen
import com.yet1other.bit.ui.common.uiApplication
import com.yet1other.bit.transport.ble.appleBleRadio
import com.yet1other.bit.ui.screens.root.launch.LaunchContent
import kotlinx.coroutines.flow.flowOf
import platform.Foundation.NSCoder
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationProtectedDataDidBecomeAvailable
import platform.UIKit.UIViewController
import platform.UserNotifications.UNNotificationResponse

/**
 * The iOS entry point, owned by the Swift `AppDelegate` (`IosApp()`). Only the UIKit parts live here
 * (ApplicationLifecycle, ComposeUIViewController); the graph, root and state live in `AppRoot` (nativeMain).
 */
class IosApp {
    private val lifecycle = ApplicationLifecycle()

    /** One for the process: the graph that a wipe makes takes the same. */
    private val inFront = lifecycle.inFront()

    private val messageNotifications = NativeMessageNotifications()

    /** Of the newest graph; null while there is none. */
    private var messageActions: MessageActions? = null

    /** No [AppRoot] before the first unlock after a restart: iOS keeps the keys and the database closed until then. */
    private val gate = nativeUnlockGate(
        protectedDataAvailable = { uiApplication()?.protectedDataAvailable == true },
        create = ::makeRoot,
    )

    // The radio and the permission controllers are made only if the database can be opened (package A).
    private fun makeRoot() = AppRoot(
        lifecycle = lifecycle,
        radio = { appleBleRadio() },
        bluetooth = { nativeBluetoothAccess(lifecycle) },
        notifications = { nativeNotificationAccess(lifecycle) },
        inFront = inFront,
        graphStarted = { graph ->
            // Never locked here: the system hides the text itself ("Show Previews").
            messageActions = graph.notifyAboutMessages(
                messageNotifications,
                inFront = inFront,
                locked = flowOf(false),
                texts = AppNotificationTexts,
            )
            graph.followOpenFiles(inFront)
            graph.deliverInBackground(lifecycle, IosBackgroundTime())
        },
    )

    /** `application(_:didFinishLaunchingWithOptions:)` */
    fun start() {
        // Before the first try, so an unlock right after it is not missed.
        NSNotificationCenter.defaultCenter.addObserverForName(
            name = UIApplicationProtectedDataDidBecomeAvailable,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            gate.open()
            gate.whenOpen(AppRoot::unlocked)
        }
        gate.whenOpen(AppRoot::start)
        gate.open()
    }

    /** `.onOpenURL` (the links of debug builds; ignored otherwise). */
    fun openUrl(url: String) = gate.whenOpen { it.openUrl(url) }

    /** A tap on a notification: the link of its `userInfo` opens the chat (ADR-057). */
    fun openLink(url: String) = gate.whenOpen { it.openLink(url) }

    /**
     * An action of a notification (ADR-058). [done] answers the system, once: after everything is stored, or when the time in the
     * background is over. The action itself waits for the unlock like everything else.
     */
    fun answerNotification(response: UNNotificationResponse, done: () -> Unit) {
        val finish = IosBackgroundTime().cover(done)
        gate.whenOpen { messageActions?.answer(response, finish) ?: finish() }
    }

    /** The Home Screen quick action "Emergency wipe" (cold launch or while running): C11, in front of whatever the system shows over the app. */
    fun openWipe() {
        SystemScreen.close()
        gate.whenOpen(AppRoot::openWipe)
    }

    /** `application(_:shouldSaveSecureApplicationState:)`; nothing to save while the app waits for the unlock. */
    fun saveState(coder: NSCoder) {
        gate.app.value?.saveState(coder)
    }

    /** `application(_:shouldRestoreSecureApplicationState:)`, called before [start]; the coder is read at once. */
    fun restoreState(coder: NSCoder) {
        val state = restore(coder)
        gate.whenOpen { it.restoreState(state) }
    }

    /**
     * [AppRoot.launch]: the app, or the one screen of a launch without a graph, until a wipe changes it. Empty while the
     * app waits for the unlock, when nobody can see it.
     */
    fun mainViewController(): UIViewController = ComposeUIViewController {
        val appRoot by gate.app.collectAsState()
        appRoot?.let { AppContent(it) }
    }

    @Composable
    private fun AppContent(appRoot: AppRoot) {
        // The swipe from the leading edge is iOS's back: it drives the tree's back dispatcher, no icon.
        PredictiveBackGestureOverlay(
            backDispatcher = appRoot.backDispatcher,
            backIcon = null,
            endEdgeEnabled = false,
            modifier = Modifier.fillMaxSize(),
        ) {
            LaunchContent(appRoot.launch)
        }
    }
}
