package com.yet1other.bit.service

import com.yet1other.bit.messaging.RuntimeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Keeps the processor awake while a mesh that may not work in the background is on its way to stop (ADR-054). The 30 s after the app left and
 * the end of the links count awake time only, so on a phone that is locked and put away the mesh and its notification would stay for long.
 *
 * Held from the leave (or from "Turn off in background" while the app is away) until the mesh is stopped, the user is back or the setting
 * goes on. [acquire] sets its own limit, [LIMIT_MILLIS]; after that it is not taken again before the next leave.
 */
class MeshStopWakeLock(private val acquire: () -> Unit, private val release: () -> Unit) {

    /** Until it is cancelled (a wipe), which lets go too. */
    suspend fun follow(inFront: Flow<Boolean>, backgroundMesh: Flow<Boolean>, mode: Flow<RuntimeMode>) {
        var held = false
        try {
            combine(inFront, backgroundMesh, mode) { front, background, now ->
                !front && !background && (now == RuntimeMode.Starting || now == RuntimeMode.Foreground)
            }.distinctUntilChanged().collect { stopping ->
                if (stopping) acquire() else if (held) release()
                held = stopping
            }
        } finally {
            if (held) release()
        }
    }

    companion object {
        /** The 30 s, the end of the links, and some room. */
        const val LIMIT_MILLIS: Long = 40_000
    }
}
