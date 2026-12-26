package com.yet1other.bit.data.identity

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.data.live.LiveRecording
import com.yet1other.bit.data.settings.FakeSettingsRepository
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.database.identity.OwnProfile
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.vault.DefaultKeyVault
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** When the mesh stops and starts again (ADR-054, amendment "Work in the background" can be switched off). */
@OptIn(ExperimentalCoroutinesApi::class)
class MeshBackgroundTest {
    private val calls = mutableListOf<String>()
    private var stopTakesMs = 0L
    private val runtime = object : MeshRuntime {
        override val mode = MutableStateFlow(RuntimeMode.Stopped)
        override fun start() {
            calls += "start"
        }

        override suspend fun stop() {
            calls += "stop"
            delay(stopTakesMs)
            calls += "stopped"
        }
    }
    private val live = object : LiveRecording {
        override fun start() {
            calls += "record"
        }
    }
    private val profile = MutableStateFlow<OwnProfile?>(OwnProfile("Me", null))
    private val identities = object : IdentityDao {
        override suspend fun exists() = true
        override fun own(): Flow<OwnProfile?> = profile
        override suspend fun create(nickname: String, avatarSeed: Int?, nowMs: Long) = Unit
        override suspend fun setNickname(nickname: String) = Unit
        override suspend fun setAvatarSeed(seed: Int) = true
    }
    private val bluetooth = object : BluetoothAccess {
        override val permission = MutableStateFlow(BluetoothPermission.Granted)
        override suspend fun request() = BluetoothPermission.Granted
        override fun openSettings() = Unit
    }
    private val presence = FakeAppPresence()
    private var refused = false

    /** How far the clock is ahead of the delays: a suspended process. */
    private var asleepMs = 0L

    private suspend fun TestScope.app(settings: SettingsRepository): DefaultIdentityRepository {
        val real = DefaultKeyVault(MemorySecretStore()).also { it.createIdentity() }
        val vault = object : KeyVault by real {
            override suspend fun identity() = if (refused) KeyVaultResult.Unavailable else real.identity()
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        return DefaultIdentityRepository(
            vault, identities, runtime, live, bluetooth, settings, WallClock { 1_000 }, presence,
            MonotonicClock { testScheduler.currentTime + asleepMs }, AppDispatchers(default = dispatcher),
        ).also { runCurrent() }
    }

    private fun TestScope.show(onScreen: Boolean) {
        presence.onScreen.value = onScreen
        runCurrent()
    }

    private fun TestScope.after(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    /** What was called since the last look. */
    private fun told() = calls.toList().also { calls.clear() }

    private val started = listOf("record", "start")
    private val stopped = listOf("stop", "stopped")

    @Test
    fun withTheSettingOnTheScreenChangesNothing() = runTest {
        app(FakeSettingsRepository())
        assertEquals(started, told(), "started by the system")
        show(true)
        show(false)
        after(60 * 60_000)
        show(true)
        assertEquals(emptyList(), told())
    }

    @Test
    fun withTheSettingOffAProcessTheSystemStartedNeverStartsTheMesh() = runTest {
        app(FakeSettingsRepository(backgroundMesh = false))
        after(60 * 60_000)
        assertEquals(emptyList(), told())

        show(true)
        assertEquals(started, told())
    }

    @Test
    fun theMeshStopsThirtySecondsAfterTheScreenAndEachLeaveCountsAnew() = runTest {
        app(FakeSettingsRepository(backgroundMesh = false))
        show(true)
        assertEquals(started, told())
        repeat(3) {
            show(false)
            after(AWAY_MS - 1)
            show(true)
            after(1_000)
        }
        assertEquals(emptyList(), told(), "back in time")

        show(false)
        after(AWAY_MS - 1)
        assertEquals(emptyList(), told())
        after(1)
        assertEquals(stopped, told())
        after(60 * 60_000)
        assertEquals(emptyList(), told())

        show(true)
        assertEquals(started, told())
        show(false)
        after(AWAY_MS)
        assertEquals(stopped, told())
    }

    @Test
    fun theSwitchActsAtOnceOutOfSightAndNotOnScreen() = runTest {
        val settings = FakeSettingsRepository()
        app(settings)
        told()
        settings.setBackgroundMesh(false)
        runCurrent()
        assertEquals(stopped, told(), "from the notification")

        show(true)
        assertEquals(started, told())
        settings.setBackgroundMesh(true)
        settings.setBackgroundMesh(false)
        settings.setBackgroundMesh(true)
        show(false)
        after(60 * 60_000)
        assertEquals(emptyList(), told())
    }

    /** The process was suspended in the wait, and goes on because the user comes back: the screen is told a moment later. */
    @Test
    fun aReturnAfterASuspendedWaitDoesNotStopFirst() = runTest {
        app(FakeSettingsRepository(backgroundMesh = false))
        show(true)
        told()
        show(false)
        after(10_000)
        asleepMs += 60 * 60_000
        after(20_000)
        after(1_000)
        show(true)
        after(60_000)
        assertEquals(emptyList(), told())

        // Awake again for something else: it stops then, if late.
        show(false)
        after(10_000)
        asleepMs += 60 * 60_000
        after(20_000)
        assertEquals(emptyList(), told())
        after(BACK_MS)
        assertEquals(stopped, told())
    }

    @Test
    fun aReturnDuringTheStopStartsAfterIt() = runTest {
        stopTakesMs = 2_300
        app(FakeSettingsRepository(backgroundMesh = false))
        show(true)
        show(false)
        told()
        after(AWAY_MS)
        show(true)
        after(1_000)
        assertEquals(listOf("stop"), told())
        after(2_000)
        assertEquals(listOf("stopped") + started, told())
    }

    @Test
    fun theMeshSettingAndThePermissionStopItAlsoOnScreen() = runTest {
        val settings = FakeSettingsRepository()
        app(settings)
        show(true)
        told()
        settings.setMeshOn(false)
        runCurrent()
        assertEquals(stopped, told())
        settings.setMeshOn(true)
        runCurrent()
        assertEquals(started, told())
        bluetooth.permission.value = BluetoothPermission.Denied
        runCurrent()
        assertEquals(stopped, told())
    }

    /** Only scans wait while location is off (Android 10 and 11): links and the advert go on. */
    @Test
    fun locationOffDoesNotStopARunningMesh() = runTest {
        app(FakeSettingsRepository())
        told()
        bluetooth.permission.value = BluetoothPermission.LocationOff
        runCurrent()
        assertEquals(emptyList(), told())
    }

    @Test
    fun keysRefusedLaterDoNotStopARunningMesh() = runTest {
        app(FakeSettingsRepository())
        told()
        refused = true
        profile.value = OwnProfile("Me again", null)
        after(1_000)
        assertEquals(emptyList(), told())
    }

    /** Settings whose reads fail from the moment [failing] is set, as a database sealed by a wipe, or from the start. */
    private inner class Failing(private val with: Exception, mesh: Boolean = false, background: Boolean = false) :
        SettingsRepository by FakeSettingsRepository() {
        val failing = MutableStateFlow(false)
        private fun read(fails: Boolean): Flow<Boolean> = flow {
            if (fails) {
                emitAll(failing.takeWhile { !it }.map { true })
                throw with
            }
            emit(true)
        }

        override val meshOn = read(mesh)
        override val backgroundMesh = read(background)
    }

    @Test
    fun aFailedReadNeitherStartsNorStopsTheMesh() = runTest {
        for (with in listOf(IllegalStateException("cannot be read"), CancellationException("sealed"))) {
            for ((mesh, background) in listOf(true to false, false to true)) {
                presence.onScreen.value = false
                val later = Failing(with, mesh, background)
                app(later)
                assertEquals(started, told())
                later.failing.value = true
                after(60_000)
                assertEquals(emptyList(), told(), "it runs on")

                app(Failing(with, mesh, background).also { it.failing.value = true })
                after(60 * 60_000)
                assertEquals(emptyList(), told(), "a possible off")
            }
        }
    }

    /** Off or on, on screen the mesh runs: a background setting that cannot be read does not matter there. */
    @Test
    fun onScreenTheMeshStartsWithoutTheBackgroundSetting() = runTest {
        app(Failing(IllegalStateException("cannot be read"), background = true).also { it.failing.value = true })
        assertEquals(emptyList(), told())
        show(true)
        assertEquals(started, told())
        show(false)
        after(60_000)
        assertEquals(emptyList(), told(), "it may say on")
    }
}
