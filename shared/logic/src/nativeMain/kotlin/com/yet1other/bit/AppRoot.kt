package com.yet1other.bit

import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.backhandler.BackDispatcher
import com.arkivanov.essenty.lifecycle.Lifecycle
import com.arkivanov.essenty.statekeeper.StateKeeperDispatcher
import com.yet1other.bit.database.driver.nativeDatabaseDriverFactory
import com.yet1other.bit.database.driver.nativeDatabaseVersionCheck
import com.yet1other.bit.di.AppGraph
import com.yet1other.bit.di.createNativeAppGraph
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.feature.root.launch.LaunchComponent
import com.yet1other.bit.feature.root.launch.launchComponent
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.vault.SecretStore
import com.yet1other.bit.vault.nativeSecretStore
import com.yet1other.bit.wipe.AppWipeSteps
import com.yet1other.bit.wipe.DatabaseSwitch
import com.yet1other.bit.wipe.SavedKeep
import com.yet1other.bit.wipe.DefaultWipeService
import com.yet1other.bit.wipe.NativePlatformWipe
import com.yet1other.bit.wipe.RadioSwitch
import com.yet1other.bit.wipe.fileWipeMarker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import platform.Foundation.NSCoder

/**
 * The graph, the top of the component tree and its saved state for an Apple app. The platform entry point passes the
 * app's [lifecycle] (iOS: `ApplicationLifecycle()`), how to make its [radio] and [bluetooth], calls [start] at launch,
 * forwards the system's state restoration to [saveState] / [restoreState] and renders [launch] once the UI is
 * created. The UI drives [backDispatcher] with its back gesture; Apple platforms have no system back of their own.
 *
 * An unfinished emergency wipe is finished first (architecture §7.5), then the database check runs (package A). When
 * the wipe fails again, or the file was saved by a newer build, no graph, radio or Bluetooth access is made, [start],
 * [openUrl] and [openWipe] do nothing, and [launch] shows only the one screen that says so. From the unfinished wipe a
 * hold that finishes it leads on as any wipe does.
 *
 * [launch] takes the restored state out of the state keeper and alone decides whether it may be used or saved: not
 * without a graph, not while a wipe runs, and never across a wipe.
 *
 * After a wipe the app does not quit (Apple forbids it, and App Review rejects apps that do): the radio of the old
 * graph is switched off and its database sealed before the files go, a new graph is built over the same secret store,
 * and [launch] shows a new root on C1. The old graph's mesh runtime and repositories stay in memory until the
 * process ends, cut off from the radio and from every database file, the new `app.db` included: a call they make
 * ends with a cancellation (review of PR 13, finding 1). Interim until `MeshRuntime.stop()` exists.
 */
class AppRoot(private val lifecycle: Lifecycle, radio: () -> BleRadio, private val bluetooth: () -> BluetoothAccess) {

    private val secrets: SecretStore = nativeSecretStore()
    private val radios = RadioSwitch(radio, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    private val databases = DatabaseSwitch()
    private val marker = fileWipeMarker(NativePlatformWipe.markerPath())
    private val keep = SavedKeep(secrets, CoroutineScope(SupervisorJob() + Dispatchers.Default), wipePending = marker::exists)
    private val wipe = DefaultWipeService(
        marker = marker,
        steps = AppWipeSteps(secrets, radios, databases, keep, NativePlatformWipe()),
        scope = MainScope(),
        afterWipe = ::reset,
    )

    private var start: AppStart =
        launchApp(wipe, radios, databases, check = ::nativeDatabaseVersionCheck, createGraph = ::newGraph)
    private val graph: AppGraph? get() = (start as? AppStart.Ready)?.graph
    private var debugLinks: (String) -> Unit = graph?.let(BuildMode::debugLinks) ?: {}
    private var stateKeeper = StateKeeperDispatcher(savedState = null)

    val backDispatcher: BackDispatcher = BackDispatcher()

    /**
     * The top of the component tree: it picks the screen for [start] and, after an emergency wipe, a new root. Made
     * on first use, after any [restoreState].
     */
    val launch: LaunchComponent by lazy {
        launchComponent(
            DefaultComponentContext(lifecycle = lifecycle, stateKeeper = stateKeeper, backHandler = backDispatcher),
            start.launch,
        )
    }

    /** Reads the identity; the mesh starts once it exists and Bluetooth is allowed (foreground only until M8). */
    fun start() {
        graph?.identityRepository
    }

    /** Debug builds: `bitmessage://debug/...` links of the device tests. Others, and a launch without a graph: ignored. */
    fun openUrl(url: String) = debugLinks(url)

    /** The Home Screen quick action "Emergency wipe": C11 (architecture §7.4). Already there after a failed resume. */
    fun openWipe() = launch.openWipe()

    fun saveState(coder: NSCoder) = save(coder, stateKeeper.save())

    fun restoreState(coder: NSCoder) {
        stateKeeper = StateKeeperDispatcher(savedState = restore(coder))
    }

    /** A graph over the current radio generation and database gate. */
    private fun newGraph(): AppGraph = createNativeAppGraph(
        radio = radios.current(),
        bluetooth = bluetooth(),
        database = databases.current(nativeDatabaseDriverFactory()),
        secrets = secrets,
        wipe = wipe,
    ).also { keep.attach(it.savedRestore) }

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
        fresh.identityRepository
    }
}

