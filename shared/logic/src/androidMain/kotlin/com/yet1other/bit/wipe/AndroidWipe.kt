package com.yet1other.bit.wipe

import android.content.Context
import com.yet1other.bit.transport.DefaultPowerProfiles
import com.yet1other.bit.transport.ble.androidBleRadio
import com.yet1other.bit.vault.SecretStore
import com.yet1other.bit.vault.androidSecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * The parts of the Android app that live outside the graph so the wipe can reach them: the secret store, the radio
 * and database switches, what a wipe keeps of Saved messages, and the wipe service. One per process.
 *
 * [restart] runs after a finished wipe: the process starts again on C1 (the old graph, its runtime and its cached
 * identity end with it). [stopMeshService] is the foreground service's stop; both run on the main thread.
 */
internal class AndroidWipe(context: Context, stopMeshService: () -> Unit, restart: () -> Unit) {
    val secrets: SecretStore = androidSecretStore(context)

    /** Outside the radio's generations, so the app's state stays known after a resumed wipe. */
    val powerProfiles = DefaultPowerProfiles()
    val radio = RadioSwitch({ androidBleRadio(context, powerProfiles) }, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    val database = DatabaseSwitch()
    private val marker = fileWipeMarker(File(context.noBackupFilesDir, MARKER).path)
    val keep = SavedKeep(secrets, CoroutineScope(SupervisorJob() + Dispatchers.Default), wipePending = marker::exists)
    val service = DefaultWipeService(
        marker = marker,
        steps = AppWipeSteps(secrets, radio, database, keep, AndroidPlatformWipe(context, stopMeshService)),
        scope = MainScope(),
        afterWipe = restart,
    )

    private companion object {
        const val MARKER = "wipe.marker"
    }
}
