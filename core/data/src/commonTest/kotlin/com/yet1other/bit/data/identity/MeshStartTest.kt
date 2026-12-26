package com.yet1other.bit.data.identity

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.state.SystemClocks
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.data.live.LiveRecording
import com.yet1other.bit.data.settings.FakeSettingsRepository
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.database.identity.OwnProfile
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.vault.DefaultKeyVault
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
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
        override fun own(): Flow<OwnProfile?> = MutableStateFlow(OwnProfile("Me", null))
        override suspend fun create(nickname: String, avatarSeed: Int?, nowMs: Long) = Unit
        override suspend fun setNickname(nickname: String) = Unit
        override suspend fun setAvatarSeed(seed: Int) = true
    }
    private val bluetooth = object : BluetoothAccess {
        override val permission = MutableStateFlow(BluetoothPermission.Granted)
        override suspend fun request() = BluetoothPermission.Granted
        override fun openSettings() = Unit
    }

    private suspend fun vault(): KeyVault = DefaultKeyVault(MemorySecretStore()).also { it.createIdentity() }

    private suspend fun repository(settings: SettingsRepository, vault: KeyVault? = null) =
        DefaultIdentityRepository(vault ?: vault(), identities, runtime, live, bluetooth, settings, WallClock { 1_000 }, FakeAppPresence(), SystemClocks.monotonic, AppDispatchers())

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

    /** iOS may refuse the keys of a locked phone: that is no missing identity, and the unlock is enough to go on. */
    @Test
    fun refusedKeysAreReadAgainAfterTheUnlockAndTheMeshStarts() = runTest {
        val refused = MutableStateFlow(true)
        val vault = vault()
        val refusing = object : KeyVault by vault {
            override suspend fun identity() = if (refused.value) KeyVaultResult.Unavailable else vault.identity()
        }
        val repository = repository(FakeSettingsRepository(meshOn = true), refusing)

        withContext(Dispatchers.Default) {
            withTimeout(10_000) { repository.state.first { it == IdentityState.Locked } }
            repository.unlocked() // too early: still refused
            delay(200)
            assertEquals(IdentityState.Locked, repository.state.value)
            assertEquals(0, starts.value)

            refused.value = false
            repository.unlocked()
            withTimeout(10_000) { repository.state.first { it is IdentityState.Ready } }
            withTimeout(10_000) { starts.first { it >= 1 } }
        }
    }

    /** The mesh read the keys later than the repository and was refused: only [UnlockRetry] can start it again. */
    @Test
    fun anUnlockAsksTheMeshToStartAgainOnlyWhileItIsOn() = runTest {
        val settings = FakeSettingsRepository(meshOn = true)
        val repository = repository(settings)
        withContext(Dispatchers.Default) {
            withTimeout(10_000) { starts.first { it == 1 } }

            repository.unlocked()
            withTimeout(10_000) { starts.first { it == 2 } }

            settings.setMeshOn(false)
            delay(200)
            repository.unlocked()
            delay(200)
        }
        assertEquals(2, starts.value)
    }
}
