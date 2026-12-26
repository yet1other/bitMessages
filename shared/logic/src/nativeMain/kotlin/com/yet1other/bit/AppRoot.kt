package com.yet1other.bit

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.backhandler.BackDispatcher
import com.arkivanov.essenty.lifecycle.Lifecycle
import com.arkivanov.essenty.statekeeper.SerializableContainer
import com.arkivanov.essenty.statekeeper.StateKeeperDispatcher
import com.yet1other.bit.background.ScreenPresence
import com.yet1other.bit.common.state.SystemClocks
import com.yet1other.bit.database.driver.nativeDatabaseDriverFactory
import com.yet1other.bit.database.driver.nativeDatabaseVersionCheck
import com.yet1other.bit.di.AppGraph
import com.yet1other.bit.di.createNativeAppGraph
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.NotificationAccess
import com.yet1other.bit.feature.root.launch.LaunchComponent
import com.yet1other.bit.feature.root.launch.launchComponent
import com.yet1other.bit.feature.root.link.AppLink
import com.yet1other.bit.media.file.NativeFileDisk
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.vault.SecretStore
import com.yet1other.bit.vault.nativeSecretStore
import com.yet1other.bit.wipe.AppWipeSteps
import com.yet1other.bit.wipe.AudioSwitch
import com.yet1other.bit.wipe.DatabaseSwitch
import com.yet1other.bit.wipe.DefaultWipeService
import com.yet1other.bit.wipe.FileSwitch
import com.yet1other.bit.wipe.MeshSwitch
import com.yet1other.bit.wipe.NativePlatformWipe
import com.yet1other.bit.wipe.RadioSwitch
import com.yet1other.bit.wipe.SavedKeep
import com.yet1other.bit.wipe.fileWipeMarker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import platform.Foundation.NSCoder

/**
 * The graph, the top of the component tree and its saved state for an Apple app. The platform entry point passes the
 * app's [lifecycle] (iOS: `ApplicationLifecycle()`), how to make its [radio], [bluetooth] and [notifications], calls
 * [start] at launch, forwards the system's state restoration to [saveState] / [restoreState] and renders [launch] once
 * the UI is created. [graphStarted] gets each graph once it runs (the notifications about messages). The UI drives
 * [backDispatcher] with its back gesture; Apple platforms have no system back of their own.
 *
 * Made only when the files can be read ([nativeUnlockGate]): its constructor already opens the keys and the database.
 *
 * An unfinished emergency wipe is finished first (architecture §7.5), then the database check runs (package A). When
 * the wipe fails again, or the file was saved by a newer build, no graph, radio or Bluetooth access is made, [start],
 * [openUrl], [openLink] and [openWipe] do nothing, and [launch] shows only the one screen that says so. From the
 * unfinished wipe a hold that finishes it leads on as any wipe does.
 *
 * [launch] takes the restored state out of the state keeper and alone decides whether it may be used or saved: not
 * without a graph, not while a wipe runs, and never across a wipe.
 *
 * After a wipe the app does not quit (Apple forbids it, and App Review rejects apps that do): the radio of the old
 * graph is switched off and its database sealed before the files go, a new graph is built over the same secret store,
 * and [launch] shows a new root on C1. The old graph's mesh is stopped, so
 * its session keys are zeroed; its repositories stay in memory until the process ends, cut off from the radio and from
 * every database file, the new `app.db` included: a call they make ends with a cancellation (review of PR 13, finding 1).
 */
class AppRoot(
    private val lifecycle: Lifecycle,
    radio: () -> BleRadio,
    private val bluetooth: () -> BluetoothAccess,
    private val notifications: () -> NotificationAccess,
    /** The app is on screen, for the life of the process: the graph that a wipe makes takes the same. */
    private val inFront: StateFlow<Boolean>,
    private val graphStarted: (AppGraph) -> Unit,
) {

    private val secrets: SecretStore = nativeSecretStore()
    private val radios = RadioSwitch(radio, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    private val databases = DatabaseSwitch()
    private val marker = fileWipeMarker(NativePlatformWipe.markerPath())
    private val keep = SavedKeep(secrets, CoroutineScope(SupervisorJob() + Dispatchers.Default), wipePending = marker::exists)
    private val audio = AudioSwitch()
    private val files = FileSwitch(NativeFileDisk())
    private val mesh = MeshSwitch(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    private val wipe = DefaultWipeService(
        marker = marker,
        steps = AppWipeSteps(secrets, radios, databases, keep, NativePlatformWipe(), audio, files, mesh),
        scope = MainScope(),
        clock = SystemClocks.monotonic,
        afterWipe = ::reset,
    )

    private var start: AppStart =
        launchApp(wipe, radios, databases, check = ::nativeDatabaseVersionCheck, createGraph = ::newGraph)
    private val graph: AppGraph? get() = (start as? AppStart.Ready)?.graph
    private var debugLinks: (String) -> Unit = graph?.let(BuildMode::debugLinks) ?: {}
    private var stateKeeper = StateKeeperDispatcher(savedState = null)

    val backDispatcher: BackDispatcher = BackDispatcher()

    /** The newest link that came before [launch] was made: the app starts with it. */
    private var startLink: AppLink? = null

    private val madeLaunch = lazy {
        launchComponent(
            DefaultComponentContext(lifecycle = lifecycle, stateKeeper = stateKeeper, backHandler = backDispatcher),
            start.launch,
            startLink,
        )
    }

    /**
     * The top of the component tree: it picks the screen for [start] and, after an emergency wipe, a new root. Made
     * on first use, after any [restoreState].
     */
    val launch: LaunchComponent by madeLaunch

    /** Reads the identity; the mesh starts once it exists and Bluetooth is allowed (foreground only until M8). */
    fun start() {
        graph?.let(::startGraph)
    }

    /**
     * A link from outside the app. Debug builds take the `bitmessage://debug/...` links of the device tests and links to
     * a chat; any other build, and a launch without a graph, ignores them (ADR-057).
     */
    fun openUrl(url: String) {
        if (BuildMode.LINKS_FROM_OUTSIDE) openLink(url)
        debugLinks(url)
    }

    /**
     * A link the app made itself, in every build: a tap on its notification opens the chat (ADR-057). iOS hands it over
     * before or after the first screen is made: before, the tree starts with it; after, the app is running.
     */
    fun openLink(url: String) {
        val link = AppLink.parse(url) ?: return
        if (madeLaunch.isInitialized()) launch.openLink(link) else startLink = link
    }

    /** The Home Screen quick action "Emergency wipe": C11 (architecture §7.4). Already there after a failed resume. */
    fun openWipe() = launch.openWipe()

    fun saveState(coder: NSCoder) = save(coder, stateKeeper.save())

    /** [state] is what [restore] read from the system's archive. */
    fun restoreState(state: SerializableContainer?) {
        stateKeeper = StateKeeperDispatcher(savedState = state)
    }

    /** The phone was unlocked: what could not read the keys while it was locked tries again. */
    fun unlocked() {
        graph?.unlockRetry?.unlocked()
    }

    /** A graph over the current radio generation and database gate. */
    private fun newGraph(): AppGraph = createNativeAppGraph(
        radio = radios.current(),
        bluetooth = bluetooth(),
        notifications = notifications(),
        presence = ScreenPresence(inFront),
        database = databases.current(nativeDatabaseDriverFactory()),
        secrets = secrets,
        wipe = wipe,
    ).also {
        keep.attach(it.savedRestore)
        audio.attach(it.audioShutdown)
        files.attach(it.fileStore)
        mesh.attach(it.meshRuntime)
    }

    /**
     * After a finished wipe (main thread): a new graph over a new radio generation and a new database gate, and a new
     * root on C1. The old graph's radio was fenced and its database sealed in the wipe's first step.
     */
    private fun reset() {
        radios.next()
        databases.next()
        val fresh = newGraph()
        val ready = AppStart.Ready(fresh)
        start = ready
        debugLinks = BuildMode.debugLinks(fresh)
        // The old root is destroyed with its saved state; the new one starts on C1 and is the one saved from now on.
        launch.showApp(ready.launch)
        startGraph(fresh)
    }

    private fun startGraph(graph: AppGraph) {
        graph.identityRepository
        graphStarted(graph)
    }
}

