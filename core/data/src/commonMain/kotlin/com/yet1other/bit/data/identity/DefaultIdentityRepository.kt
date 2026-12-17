package com.yet1other.bit.data.identity

import com.yet1other.bit.common.state.WallClock
import com.yet1other.bit.crypto.Fingerprint
import com.yet1other.bit.database.identity.IdentityDao
import com.yet1other.bit.data.live.LiveRecording
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.identity.IdentityKeysView
import com.yet1other.bit.domain.identity.IdentityRepository
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.identity.MyIdentity
import com.yet1other.bit.domain.identity.Nickname
import com.yet1other.bit.domain.settings.SettingsRepository
import com.yet1other.bit.messaging.MeshRuntime
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The identity of this phone: keys in the vault, nickname in the `identity` row. Onboarding makes the keys
 * ([prepare], only when the vault has none, ADR-005) and then the row ([finish]). This class also starts the mesh,
 * once, when the identity is Ready, Bluetooth is allowed and the mesh setting is on, so neither app has to, and with
 * it the Live area's recording. This is the only caller of [MeshRuntime.start]: with the mesh off, opening the app or a
 * system restart of the Android service starts nothing.
 */
@SingleIn(AppScope::class)
@Inject
internal class DefaultIdentityRepository(
    private val vault: KeyVault,
    private val identities: IdentityDao,
    private val runtime: MeshRuntime,
    private val live: LiveRecording,
    private val bluetooth: BluetoothAccess,
    private val settings: SettingsRepository,
    private val wall: WallClock,
) : IdentityRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutableState = MutableStateFlow<IdentityState>(IdentityState.Loading)
    private val lock = Mutex()
    private var keys: IdentityKeys? = null

    override val state: StateFlow<IdentityState> = mutableState.asStateFlow()

    init {
        scope.launch {
            identities.nickname().collect { nickname -> refresh(nickname) }
        }
        scope.launch {
            combine(mutableState, bluetooth.permission, meshOnOrOff()) { state, permission, meshOn ->
                state is IdentityState.Ready && permission == BluetoothPermission.Granted && meshOn
            }
                // The setting emits again on every write to the setting table: only a change may start the mesh.
                .distinctUntilChanged()
                .collect { ready ->
                    if (ready) {
                        // Live recording first: start() returns subscribed to the source, so it hears what the mesh
                        // delivers.
                        live.start()
                        runtime.start()
                    }
                }
        }
    }

    /**
     * The mesh setting, read as off once a read of it fails: an unreadable database (a sealed gate after a wipe, a
     * file that will not open) must neither crash the app from this scope nor start the mesh the user may have turned
     * off. The flow ends there, so the mesh stays off until the next launch reads the setting again.
     */
    private fun meshOnOrOff(): Flow<Boolean> = settings.meshOn.catch { emit(false) }

    private suspend fun refresh(nickname: String?) = lock.withLock {
        mutableState.value = when (val result = vault.identity()) {
            is KeyVaultResult.Present -> {
                keys = result.value
                if (nickname == null) IdentityState.NeedsOnboarding else IdentityState.Ready(MyIdentity(nickname, view(result.value)))
            }
            // No keys: onboarding. A row without keys is the runtime's Failed case (ADR-005), never a new identity.
            KeyVaultResult.Absent -> if (nickname == null) IdentityState.NeedsOnboarding else IdentityState.Failed
            KeyVaultResult.Unavailable -> IdentityState.Locked
            is KeyVaultResult.Failed -> IdentityState.Failed
        }
    }

    override suspend fun prepare(): IdentityKeysView? = lock.withLock {
        keys?.let { return@withLock view(it) }
        if (identities.exists()) return@withLock null
        val made = when (val current = vault.identity()) {
            is KeyVaultResult.Present -> current.value
            KeyVaultResult.Absent -> (vault.createIdentity() as? KeyVaultResult.Present)?.value
            else -> null
        } ?: return@withLock null
        keys = made
        view(made)
    }

    override suspend fun finish(nickname: String): Boolean {
        val name = Nickname.normalize(nickname) ?: return false
        if (prepare() == null) return false
        identities.create(name, wall.nowEpochMs()) // the nickname flow moves the state to Ready
        return true
    }

    override suspend fun rename(nickname: String): Boolean {
        val name = Nickname.normalize(nickname) ?: return false
        identities.setNickname(name)
        return true
    }

    private fun view(keys: IdentityKeys) = IdentityKeysView(
        fingerprint = Fingerprint.display(keys.fingerprint),
        colorIndex = (keys.fingerprint[0].toInt() and 0xFF) % IDENTITY_COLORS,
        // Placeholder until verification (M5) defines the rotating one-time QR payload (ADR-013). It carries
        // nothing of the identity: no PeerId, no fingerprint, no key.
        qrText = QR_PLACEHOLDER,
    )

    private companion object {
        const val IDENTITY_COLORS = 8
        const val QR_PLACEHOLDER = "bitmessage:verify-in-a-later-version"
    }
}
