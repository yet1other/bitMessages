package com.yet1other.bit.data.identity

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.crypto.Fingerprint
import com.yet1other.bit.data.live.LiveRecording
import com.yet1other.bit.data.peer.avatarOf
import com.yet1other.bit.data.peer.toDomain
import com.yet1other.bit.data.storage.stored
import com.yet1other.bit.database.failure.readAgain
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.database.identity.OwnProfile
import com.yet1other.bit.domain.device.AppPresence
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.identity.IdentityKeysView
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.identity.Nickname
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.AvatarSeed
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.yet1other.bit.transport.PeerId as TransportPeerId

/**
 * The identity of this phone: keys in the vault, nickname and avatar in the `identity` row. Onboarding makes the keys
 * ([prepare], only when the vault has none, ADR-005) and then the row ([finish]). This class also starts and
 * stops the mesh, by the rule of [meshWish], so neither app has to, and starts the Live area's recording with it. This is the only caller of
 * [MeshRuntime.start] and [MeshRuntime.stop]: with the mesh off, opening the app or a system restart of the Android service starts nothing. A wipe
 * does not go through here: it cuts the radio itself. After [unlocked] it tries again what refused keys held back.
 */
@SingleIn(AppScope::class)
@Inject
internal class DefaultIdentityRepository(
    private val vault: KeyVault,
    private val identities: IdentityDao,
    private val runtime: MeshRuntime,
    private val live: LiveRecording,
    bluetooth: BluetoothAccess,
    settings: SettingsRepository,
    private val wall: WallClock,
    presence: AppPresence,
    clock: MonotonicClock,
    dispatchers: AppDispatchers,
) : IdentityRepository, UnlockRetry {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val mutableState = MutableStateFlow<IdentityState>(IdentityState.Loading)
    private val lock = Mutex()
    private var keys: IdentityKeys? = null

    /** Counts [unlocked]: a new one asks a mesh that found the keys refused to start again. */
    private val unlocks = MutableStateFlow(0)

    override val state: StateFlow<IdentityState> = mutableState.asStateFlow()

    init {
        scope.launch {
            identities.own().readAgain(READ).collect { own -> refresh(own) }
        }
        scope.launch {
            var on = false
            combine(meshWish(mutableState, bluetooth, settings, presence, clock), unlocks, ::Pair)
                // An unlock counts only for a mesh that should run.
                .distinctUntilChanged { (before, unlock), (now, nextUnlock) -> before == now && (now != MeshWish.Run || unlock == nextUnlock) }
                .collect { (wish, _) ->
                    when (wish) {
                        MeshWish.Run -> {
                            // Live recording first: start() returns subscribed to the source, so it hears what the mesh
                            // delivers. It goes on over a stop: the source is one for the process.
                            live.start()
                            runtime.start()
                            on = true
                        }
                        MeshWish.Keep -> Unit
                        // A start that is asked for meanwhile waits: the runtime would do it after the stop too.
                        MeshWish.Stop -> if (on) {
                            runtime.stop()
                            on = false
                        }
                    }
                }
        }
    }

    override fun unlocked() {
        unlocks.update { it + 1 }
        scope.launch {
            if (mutableState.value != IdentityState.Locked) return@launch
            // Not under the lock: it can wait long for the database, and [prepare] must not wait with it.
            val own = identities.own().readAgain(READ).first()
            lock.withLock { if (mutableState.value == IdentityState.Locked) read(own) }
        }
    }

    private suspend fun refresh(own: OwnProfile?) = lock.withLock { read(own) }

    /** Under [lock]. */
    private suspend fun read(own: OwnProfile?) {
        mutableState.value = when (val result = vault.identity()) {
            is KeyVaultResult.Present -> {
                keys = result.value
                if (own == null) IdentityState.NeedsOnboarding else IdentityState.Ready(identity(own, result.value))
            }
            // No keys: onboarding. A row without keys is the runtime's Failed case (ADR-005), never a new identity.
            KeyVaultResult.Absent -> if (own == null) IdentityState.NeedsOnboarding else IdentityState.Failed
            KeyVaultResult.Unavailable -> IdentityState.Locked
            is KeyVaultResult.Failed -> IdentityState.Failed
        }
    }

    override suspend fun prepare(): IdentityKeysView? = lock.withLock {
        keys?.let { return@withLock view(it) }
        if (stored { identities.exists() }) return@withLock null
        val made = when (val current = vault.identity()) {
            is KeyVaultResult.Present -> current.value
            KeyVaultResult.Absent -> (vault.createIdentity() as? KeyVaultResult.Present)?.value
            else -> null
        } ?: return@withLock null
        keys = made
        view(made)
    }

    override suspend fun finish(nickname: String, avatar: Avatar?): Boolean {
        val name = Nickname.normalize(nickname) ?: return false
        val seed = avatar?.let { AvatarSeed.of(it).bits }
        if (prepare() == null) return false
        stored { identities.create(name, seed, wall.nowEpochMs()) } // the nickname flow moves the state to Ready
        return true
    }

    override suspend fun rename(nickname: String): Boolean {
        val name = Nickname.normalize(nickname) ?: return false
        stored { identities.setNickname(name) }
        return true
    }

    override suspend fun setAvatar(avatar: Avatar): Boolean = stored { identities.setAvatarSeed(AvatarSeed.of(avatar).bits) }

    private fun identity(own: OwnProfile, keys: IdentityKeys) = MyIdentity(
        nickname = own.nickname,
        keys = view(keys),
        // Over the nickname as others see it, so a letter is the same letter on every phone.
        avatar = avatar(keys, own.avatarSeed, Nickname.shown(own.nickname)),
    )

    private fun avatar(keys: IdentityKeys, seed: Int?, nickname: String?) =
        avatarOf(TransportPeerId.of(keys.peerId).toDomain(), seed?.toLong(), nickname)

    private fun view(keys: IdentityKeys) = IdentityKeysView(
        fingerprint = Fingerprint.display(keys.fingerprint),
        colorIndex = (keys.fingerprint[0].toInt() and 0xFF) % IDENTITY_COLORS,
        // Placeholder until verification (M5) defines the rotating one-time QR payload (ADR-013). It carries
        // nothing of the identity: no PeerId, no fingerprint, no key.
        qrText = QR_PLACEHOLDER,
        defaultAvatar = avatar(keys, seed = null, nickname = null),
    )

    private companion object {
        const val IDENTITY_COLORS = 8
        const val READ = "read the own profile"
        const val QR_PLACEHOLDER = "bitmessage:verify-in-a-later-version"
    }
}
