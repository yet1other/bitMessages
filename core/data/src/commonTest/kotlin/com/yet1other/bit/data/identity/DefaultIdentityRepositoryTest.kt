package com.yet1other.bit.data.identity

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.bytes.readLongAt
import com.yet1other.bit.common.state.SystemClocks
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.crypto.DefaultAvatar
import com.yet1other.bit.data.FailingDriver
import com.yet1other.bit.data.live.LiveRecording
import com.yet1other.bit.data.settings.FakeSettingsRepository
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.identity.OwnProfile
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.AvatarSeed
import com.yet1other.bit.domain.storage.NotStoredException
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.messaging.RuntimeMode
import com.yet1other.bit.testing.MemorySecretStore
import com.yet1other.bit.testing.inMemoryDatabaseDriverFactory
import com.yet1other.bit.vault.DefaultKeyVault
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Your own nickname and avatar, over a real database, on the JVM and on iOS. */
class DefaultIdentityRepositoryTest {
    private val vault = DefaultKeyVault(MemorySecretStore())
    private val disk = FailingDriver((inMemoryDatabaseDriverFactory().create(null) as DriverResult.Ok).driver)
    private val database = AppDatabase(disk)
    private val io = Dispatchers.Default.limitedParallelism(1)
    private val daos = DatabaseDaos.create(database, AppDispatchers(default = io, io = io, unconfined = io))

    /** Another one over the same vault and database is a restart. */
    private fun repository(vault: KeyVault = this.vault) = DefaultIdentityRepository(
        vault,
        daos.identities,
        object : MeshRuntime {
            override val mode = MutableStateFlow(RuntimeMode.Stopped)
            override fun start() = Unit
            override suspend fun stop() = Unit
        },
        object : LiveRecording {
            override fun start() = Unit
        },
        object : BluetoothAccess {
            override val permission = MutableStateFlow(BluetoothPermission.Denied)
            override suspend fun request() = BluetoothPermission.Denied
            override fun openSettings() = Unit
        },
        FakeSettingsRepository(meshOn = false),
        WallClock { 1_000 },
        FakeAppPresence(), SystemClocks.monotonic, AppDispatchers(),
    )

    private suspend fun DefaultIdentityRepository.await(what: String, matches: (MyIdentity) -> Boolean): MyIdentity =
        withContext(Dispatchers.Default) {
            checkNotNull(
                runCatching {
                    withTimeout(10_000) { state.filterIsInstance<IdentityState.Ready>().first { matches(it.identity) }.identity }
                }.getOrNull(),
            ) { "timed out: $what, at ${state.value::class.simpleName}" }
        }

    @Test
    fun theDefaultOfTheKeyUntilYouChooseAndTheChoiceSurvivesARestart() = runTest {
        val repository = repository()
        assertTrue(repository.finish("Kim", avatar = null))
        val keys = assertIs<KeyVaultResult.Present<IdentityKeys>>(vault.identity()).value
        val default = AvatarSeed(DefaultAvatar.seed(keys.peerId.readLongAt(0))).avatarOrNull(null)
        assertEquals(default, repository.await("onboarded") { true }.avatar)

        assertTrue(repository.setAvatar(Avatar.Emoji(index = 5, color = 1)))
        assertEquals("Kim", repository.await("the choice") { it.avatar == Avatar.Emoji(5, 1) }.nickname)
        assertTrue(repository.rename("Lee"))
        assertEquals(Avatar.Emoji(5, 1), repository.await("the new nickname") { it.nickname == "Lee" }.avatar)

        assertEquals(Avatar.Emoji(5, 1), repository().await("the restart") { true }.avatar)
    }

    /** Others see your code and no name, so they draw the default instead of a letter; you see the same. */
    @Test
    fun aLetterNeedsANameOthersCanSee() = runTest {
        vault.createIdentity()
        daos.identities.create("#3F2A", avatarSeed = null, nowMs = 1)
        daos.identities.setAvatarSeed(0x200012)
        assertIs<Avatar.Shape>(repository().await("the stored name") { true }.avatar)

        daos.identities.setNickname("Kim")
        assertEquals(Avatar.Letter(18), repository().await("a name") { it.nickname == "Kim" }.avatar)
    }

    /** The screen of the app and the start of the mesh hang on this one read. */
    @Test
    fun aProfileThatCannotBeReadIsReadAgain() = runTest {
        assertTrue(repository().finish("Kim", avatar = null))
        var refused = 0
        disk.fails = { sql -> sql.trimStart().startsWith("SELECT") && refused++ == 0 }
        assertEquals("Kim", repository().await("the second read") { true }.nickname)
        assertTrue(refused > 1)
    }

    /** The phone is unlocked while the database cannot be read: that wait holds nobody else up. */
    @Test
    fun anUnlockThatWaitsForTheDatabaseDoesNotHoldUpPrepare() = runTest {
        val locked = object : KeyVault by vault {
            override suspend fun identity() = KeyVaultResult.Unavailable
        }
        val repository = repository(locked)
        withContext(Dispatchers.Default) {
            withTimeout(10_000) { repository.state.first { it == IdentityState.Locked } }
            var refused = 0
            disk.fails = { sql -> sql.trimStart().startsWith("SELECT").also { if (it) refused++ } }
            repository.unlocked()
            withTimeout(10_000) { while (refused == 0) delay(5) }
            assertFailsWith<NotStoredException> { withTimeout(5_000) { repository.prepare() } }
        }
    }

    @Test
    fun beforeOnboardingEndedThereIsNothingToChange() = runTest {
        val repository = repository()
        assertFalse(repository.setAvatar(Avatar.Shape(1, 1)))

        repository.finish("Kim", avatar = null)
        assertEquals(null, daos.identities.own().first()?.avatarSeed, "the early choice left nothing")
    }

    @Test
    fun anAvatarOutsideTheTablesIsNotStored() = runTest {
        val repository = repository()
        repository.finish("Kim", avatar = null)
        assertFailsWith<IllegalArgumentException> { repository.setAvatar(Avatar.Shape(Avatar.SHAPES, 0)) }
        assertEquals(null, daos.identities.own().first()?.avatarSeed)
    }

    /** ADR-055 §2: an older build stored such names. Only what is announced is repaired; the owner edits the rest. */
    @Test
    fun aStoredNicknameThatIsNoLongerAllowedStaysUntilItsOwnerChangesIt() = runTest {
        vault.createIdentity()
        daos.identities.create("C#", avatarSeed = null, nowMs = 1)
        val repository = repository()
        assertEquals("C#", repository.await("the stored name") { true }.nickname)

        assertFalse(repository.rename("C# 2"))
        assertEquals("C#", daos.identities.own().first()?.nickname, "a refused name changes nothing")
        assertTrue(repository.rename("C"))
        assertEquals("C", repository.await("the new name") { it.nickname == "C" }.nickname)
    }

    @Test
    fun onboardingRefusesANumberSign() = runTest {
        val repository = repository()
        assertFalse(repository.finish("Kim #3F2A", avatar = null))
        assertFalse(daos.identities.exists())
        assertTrue(repository.finish("Kim", avatar = null))
    }

    /** What onboarding shows before there is an identity is what everybody sees after it. */
    @Test
    fun theDefaultBeforeOnboardingEndsIsTheAvatarAfterIt() = runTest {
        val repository = repository()
        val before = checkNotNull(repository.prepare()).defaultAvatar
        assertEquals(null, daos.identities.own().first())

        assertTrue(repository.finish("Kim", avatar = null))

        val me = repository.await("onboarded") { true }
        assertEquals(before, me.avatar)
        assertEquals(before, me.keys.defaultAvatar)
        assertEquals(null, daos.identities.own().first()?.avatarSeed, "the default is not stored")
        assertTrue(repository.setAvatar(if (before == Avatar.Shape(1, 1)) Avatar.Shape(2, 2) else Avatar.Shape(1, 1)))
        assertEquals(before, repository.await("the choice") { it.avatar != before }.keys.defaultAvatar)
    }

    /** The announce goes with the first profile it reads: a nickname alone would show others the default first. */
    @Test
    fun theChosenAvatarIsThereWithTheFirstNickname() = runTest {
        val repository = repository()
        repository.prepare()
        val profiles = async(start = CoroutineStart.UNDISPATCHED) { daos.identities.own().filterNotNull().first() }
        val states = async(start = CoroutineStart.UNDISPATCHED) { repository.state.filterIsInstance<IdentityState.Ready>().first() }

        assertTrue(repository.finish("Kim", Avatar.Emoji(index = 5, color = 1)))

        assertEquals(OwnProfile("Kim", 0x100501), profiles.await())
        assertEquals(Avatar.Emoji(5, 1), states.await().identity.avatar)
    }

    @Test
    fun aRefusedNicknameOrAvatarWritesNothing() = runTest {
        val repository = repository()
        assertFalse(repository.finish("Kim #1", Avatar.Shape(1, 1)))
        assertFailsWith<IllegalArgumentException> { repository.finish("Kim", Avatar.Shape(Avatar.SHAPES, 0)) }
        assertEquals(null, daos.identities.own().first())
    }
}
