package com.yet1other.bit.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Decides whether a start that the system made, with no activity, may keep the mesh service: a restart of the
 * sticky service after the process was killed, the boot after the first unlock, or an update of the app. The
 * checks run in this order, and each one only after the one before it passed:
 *
 * 1. [unlocked]: the user unlocked the phone once since it booted. Before that the keys and the database may not be
 *    readable, so nothing else is touched.
 * 2. [appReady]: the launch of the app is [com.yet1other.bit.AppStart.Ready]. Reading it runs the launch itself: an
 *    unfinished wipe first, then the database version, then the graph. Nothing below runs without it, so no
 *    Bluetooth access and no graph either.
 * 3. [wiping]: no emergency wipe started in this process. Checked again at the end, so a wipe always wins.
 * 4. [permitted]: the Bluetooth permissions are granted (Android 14 refuses a `connectedDevice` service without them).
 * 5. [meshOn]: the mesh setting is on. A read that fails counts as off, as in the start condition of the identity
 *    repository: no crash, and no mesh against a choice to keep it off.
 * 6. [backgroundMesh]: the user lets the mesh work in the background (ADR-054, amendment 2026-12-25). Read as [meshOn] is. When it goes
 *    off during the steps after it, they end: such a mesh stops, and no wait would.
 * 7. [identityReady]: the identity is Ready. Reading it starts the mesh, as at an ordinary launch.
 * 8. [meshRunning]: the mesh reached its running mode, within [timeoutMillis] for everything from step 5 on.
 *
 * Every refusal is quiet: the caller stops the service, or never starts it, and tries nothing again.
 */
class MeshSystemStart(
    private val unlocked: () -> Boolean,
    private val appReady: () -> Boolean,
    private val wiping: () -> Boolean,
    private val permitted: () -> Boolean,
    private val meshOn: suspend () -> Boolean,
    private val backgroundMesh: Flow<Boolean>,
    /** The first identity state that is not loading is Ready. */
    private val identityReady: suspend () -> Boolean,
    /** The mesh reached its running mode, false when it ended in another one (no identity, locked, failed). */
    private val meshRunning: suspend () -> Boolean,
    private val timeoutMillis: Long = TIMEOUT_MILLIS,
) {
    enum class Result { Go, Locked, AppNotReady, Wiping, NoPermission, MeshOff, BackgroundOff, NoIdentity, MeshNotRunning, TimedOut }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun decide(): Result {
        if (!unlocked()) return Result.Locked
        if (!appReady()) return Result.AppNotReady
        if (wiping()) return Result.Wiping
        if (!permitted()) return Result.NoPermission
        val result = withTimeoutOrNull(timeoutMillis) {
            if (!meshOnOrOff()) return@withTimeoutOrNull Result.MeshOff
            backgroundMesh
                .catch { emit(false) }
                .distinctUntilChanged()
                .mapLatest { on ->
                    when {
                        !on -> Result.BackgroundOff
                        !identityReady() -> Result.NoIdentity
                        !meshRunning() -> Result.MeshNotRunning
                        else -> Result.Go
                    }
                }
                .first()
        } ?: Result.TimedOut
        return if (result == Result.Go && wiping()) Result.Wiping else result
    }

    /**
     * [meshOn], false when the read fails: an unreadable `setting` table, or the database gate sealed by a wipe, which
     * throws a [kotlin.coroutines.cancellation.CancellationException] of its own. Only the timeout's cancellation of
     * this coroutine is passed on.
     */
    private suspend fun meshOnOrOff(): Boolean = try {
        meshOn()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }

    companion object {
        /** Below the time a boot receiver has with goAsync; a mesh that takes longer starts the next time the app opens. */
        const val TIMEOUT_MILLIS: Long = 8_000
    }
}
