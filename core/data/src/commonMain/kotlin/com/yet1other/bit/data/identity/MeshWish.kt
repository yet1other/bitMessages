package com.yet1other.bit.data.identity

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.domain.device.AppPresence
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.settings.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

/** Whether the mesh should run. In this order: of several conditions the lowest counts, of several reasons the highest. */
internal enum class MeshWish {
    Stop,

    /** Something could not be read. It may say no, so the mesh does not start; it may say yes, so one that runs goes on. */
    Keep,
    Run,
}

/**
 * The rule of ADR-054 (amendment 2026-12-25): the identity is Ready, Bluetooth is allowed, [SettingsRepository.meshOn], and either
 * [SettingsRepository.backgroundMesh] or the app is on screen or left it less than [AWAY_MS] ago.
 */
internal fun meshWish(
    identity: Flow<IdentityState>,
    bluetooth: BluetoothAccess,
    settings: SettingsRepository,
    presence: AppPresence,
    clock: MonotonicClock,
): Flow<MeshWish> = combine(
    identity.map(::wishOf),
    bluetooth.permission.map(::wishOf),
    settings.meshOn.wish(),
    settings.backgroundMesh.wish(),
    presence.here(clock),
) { ready, permitted, on, background, here -> minOf(ready, permitted, on, maxOf(background, if (here) MeshWish.Run else MeshWish.Stop)) }
    .distinctUntilChanged()

private fun wishOf(identity: IdentityState): MeshWish = when (identity) {
    is IdentityState.Ready -> MeshWish.Run
    IdentityState.NeedsOnboarding -> MeshWish.Stop
    // Keys that the phone refuses now: a mesh that runs has its own.
    IdentityState.Loading, IdentityState.Locked, IdentityState.Failed -> MeshWish.Keep
}

private fun wishOf(permission: BluetoothPermission): MeshWish = when (permission) {
    BluetoothPermission.Granted -> MeshWish.Run
    // The permission is there, only scans have to wait.
    BluetoothPermission.LocationOff -> MeshWish.Keep
    BluetoothPermission.NotAsked, BluetoothPermission.Denied -> MeshWish.Stop
}

/**
 * A read that the database refuses is done again by the settings, and the last value counts meanwhile. Any other failure (the database sealed by a
 * wipe, a mistake of ours) counts as unread until the next launch: it must neither crash the app from this scope nor start or stop the mesh.
 */
private fun Flow<Boolean>.wish(): Flow<MeshWish> =
    map { if (it) MeshWish.Run else MeshWish.Stop }.onStart { emit(MeshWish.Keep) }.catch { emit(MeshWish.Keep) }

/**
 * On screen, or left less than [AWAY_MS] ago. A process that never showed a screen is not here.
 *
 * The system can suspend a process out of sight, and the wait then ends when it goes on, which can be because the user comes back: the screen is
 * told a moment later. So after a wait that ended too late the screen gets [BACK_MS] first, or the mesh would stop and start again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun AppPresence.here(clock: MonotonicClock): Flow<Boolean> = flow {
    var seen = false
    emitAll(
        onScreen.transformLatest { onScreen ->
            if (onScreen) {
                seen = true
            } else if (seen) {
                var wait = AWAY_MS
                while (true) {
                    val from = clock.nowMs()
                    delay(wait)
                    if (clock.nowMs() - from < wait + LATE_MS) break
                    wait = BACK_MS
                }
            }
            emit(onScreen)
        },
    )
}

/** A picker or the camera over the app is shorter than this. */
internal const val AWAY_MS = 30_000L
internal const val BACK_MS = 5_000L

/** A wait that ends this much too late was suspended. */
private const val LATE_MS = 2_000L
