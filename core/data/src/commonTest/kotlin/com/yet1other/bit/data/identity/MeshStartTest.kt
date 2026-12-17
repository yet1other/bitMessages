package com.yet1other.bit.data.identity

import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.data.live.LiveRecording
import com.yet1other.bit.data.settings.FakeSettingsRepository
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.vault.DefaultKeyVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

/** The repository is the only caller of [MeshRuntime.start]; the mesh setting decides whether it calls it. */
class MeshStartTest {

    private val starts = MutableStateFlow(0)
    private val runtime = object : MeshRuntime {
        override val mode = MutableStateFlow(RuntimeMode.Stopped)
        override suspend fun stop() = Unit

        override fun start() {
            starts.value++
        }
    }
    private val live = object : LiveRecording {
        override fun start() = Unit
    }
    private val identities = object : IdentityDao {
        override suspend fun exists() = true
        override fun nickname(): Flow<String?> = MutableStateFlow("Me")
        override suspend fun create(nickname: String, nowMs: Long) = Unit
        override suspend fun setNickname(nickname: String) = Unit
    }
    private val bluetooth = object : BluetoothAccess {
        override val permission = MutableStateFlow(BluetoothPermission.Granted)
        override suspend fun request() = BluetoothPermission.Granted
        override fun openSettings() = Unit
    }

    private suspend fun repository(settings: SettingsRepository): DefaultIdentityRepository {
        val vault = DefaultKeyVault(MemorySecretStore()).also { it.createIdentity() }
        return DefaultIdentityRepository(vault, identities, runtime, live, bluetooth, settings, WallClock { 1_000 })
    }

    @Test
    fun theMeshStartsWhenItIsOn() = runTest {
        repository(FakeSettingsRepository(meshOn = true))

        withContext(Dispatchers.Default) { withTimeout(10_000) { starts.first { it == 1 } } }
    }

    @Test
    fun theMeshDoesNotStartWhileItIsOffAndStartsOnceTurnedOn() = runTest {
        val settings = FakeSettingsRepository(meshOn = false)
        val repository = repository(settings)

        withContext(Dispatchers.Default) {
            withTimeout(10_000) { repository.state.first { it is IdentityState.Ready } }
            // Ready and permitted, but off: give the collector time to act on it, then check that it did not start.
            delay(200)
        }
        assertEquals(0, starts.value)

        settings.setMeshOn(true)

        withContext(Dispatchers.Default) { withTimeout(10_000) { starts.first { it == 1 } } }
    }

    @Test
    fun aWriteOfTheSameSettingDoesNotStartTheMeshAgain() = runTest {
        val settings = FakeSettingsRepository(meshOn = true)
        repository(settings)
        withContext(Dispatchers.Default) { withTimeout(10_000) { starts.first { it == 1 } } }

        settings.setMeshOn(true)
        settings.setMeshOn(true)
        withContext(Dispatchers.Default) { delay(200) }

        assertEquals(1, starts.value)
    }

    @Test
    fun aSettingThatCannotBeReadKeepsTheMeshOffWithoutACrash() = runTest {
        // runTest fails on an exception that escapes the repository's scope, so this also checks there is none.
        val settings = object : SettingsRepository by FakeSettingsRepository() {
            override val meshOn: Flow<Boolean> = flow { throw IllegalStateException("setting table cannot be read") }
        }
        val repository = repository(settings)

        withContext(Dispatchers.Default) {
            withTimeout(10_000) { repository.state.first { it is IdentityState.Ready } }
            delay(200)
        }
        assertEquals(0, starts.value)
    }
}
