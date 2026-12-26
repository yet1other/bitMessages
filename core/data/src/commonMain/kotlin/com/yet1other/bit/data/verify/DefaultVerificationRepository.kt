package com.yet1other.bit.data.verify

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.crypto.PublicKeys
import com.yet1other.bit.crypto.VerifyNumbers
import com.yet1other.bit.data.peer.peerOf
import com.yet1other.bit.data.peer.toDomain
import com.yet1other.bit.data.peer.toTransport
import com.yet1other.bit.data.storage.shown
import com.yet1other.bit.database.failure.databaseCall
import com.yet1other.bit.database.verify.VerifyDao
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerRepository
import com.yet1other.bit.domain.verify.CheckCode
import com.yet1other.bit.domain.verify.MyCode
import com.yet1other.bit.domain.verify.SafetyNumber
import com.yet1other.bit.domain.verify.ScanStep
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.domain.verify.VerifiedPeer
import com.yet1other.bit.domain.verify.VerifyRequest
import com.yet1other.bit.messaging.ScanProgress
import com.yet1other.bit.messaging.Verification
import com.yet1other.bit.vault.IdentityKeys
import com.yet1other.bit.vault.KeyVault
import com.yet1other.bit.vault.KeyVaultResult
import com.yet1other.bit.transport.PeerId as TransportPeerId
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlin.time.Instant

/** The exchange and the marks are messaging's ([Verification]); this gives them their people, and the safety number of the stored keys. */
@Inject
internal class DefaultVerificationRepository(
    private val verification: Verification,
    private val rows: VerifyDao,
    private val peers: PeerRepository,
    private val vault: KeyVault,
    private val dispatchers: AppDispatchers,
) : VerificationRepository {

    override val myCode: Flow<MyCode> = verification.codes.map { MyCode(it.text, it.fingerprint) }.flowOn(dispatchers.default)

    override fun scan(text: String, expected: PeerId?): Flow<ScanStep> =
        verification.scan(text, expected?.toTransport()).map { it.toDomain() }.flowOn(dispatchers.default)

    // The person of now: a name can arrive while the question is up.
    @OptIn(ExperimentalCoroutinesApi::class)
    override val request: Flow<VerifyRequest?> = verification.question
        .flatMapLatest { asked ->
            if (asked == null) flowOf(null)
            else peers.peer(asked.peer.toDomain()).map { VerifyRequest(asked.id, it, asked.fingerprint, CheckCode(asked.checkCode)) }
        }
        .distinctUntilChanged().flowOn(dispatchers.default)

    override suspend fun answer(request: VerifyRequest, match: Boolean): Boolean = verification.answer(request.id, match)

    // Slow on purpose, and the row is read again after every write to a peer: only for other keys.
    override fun safetyNumber(peer: PeerId): Flow<SafetyNumber?> = keysOf(peer)
        .distinctUntilChanged { old, new -> old?.fingerprint.contentEquals(new?.fingerprint) }
        .map { theirs ->
            val own = own()
            if (theirs == null || own == null) null else SafetyNumber(VerifyNumbers.safetyNumber(PublicKeys(own.noiseStatic.publicKey, own.signing.publicKey), theirs))
        }
        .flowOn(dispatchers.default).shown("read the keys of a peer")

    override suspend fun confirmSafetyNumber(peer: PeerId): Boolean {
        val keys = databaseCall("read the keys of a peer") { keysOf(peer).first() }.getOrNull() ?: return false
        return verification.confirm(peer.toTransport(), keys.fingerprint)
    }

    override suspend fun unverify(peer: PeerId): Boolean = verification.unverify(peer.toTransport())

    override val verified: Flow<List<VerifiedPeer>> = rows.verified().map { all ->
        all.map { row ->
            val id = TransportPeerId.of(row.peer_id).toDomain()
            VerifiedPeer(
                peerOf(id, row.nickname, row.avatar_seed, row.last_seen, known = row.user_wrote, blocked = row.blocked, verified = true),
                since = Instant.fromEpochMilliseconds(row.verified_at),
            )
        }
    }.distinctUntilChanged().flowOn(dispatchers.default).shown("read the verified peers")

    private suspend fun own(): IdentityKeys? = (vault.identity() as? KeyVaultResult.Present)?.value

    private fun keysOf(peer: PeerId): Flow<PublicKeys?> =
        rows.keys(peer.toTransport().toBytes()).map { row -> row?.let { PublicKeys(it.noise_key, it.signing_key) } }

    private suspend fun person(id: TransportPeerId): Peer = peers.peer(id.toDomain()).first()

    private suspend fun ScanProgress.toDomain(): ScanStep = when (this) {
        is ScanProgress.Waiting -> ScanStep.Waiting(person(peer), CheckCode(checkCode))
        is ScanProgress.Verified -> ScanStep.Verified(person(peer))
        is ScanProgress.SawDifferentCode -> ScanStep.SawDifferentCode(person(peer))
        is ScanProgress.OtherPerson -> ScanStep.OtherPerson(person(peer))
        ScanProgress.Failed.NotACode -> ScanStep.Failed.NotACode
        ScanProgress.Failed.Yours -> ScanStep.Failed.Yours
        ScanProgress.Failed.NotNear -> ScanStep.Failed.NotNear
        ScanProgress.Failed.TooOld -> ScanStep.Failed.TooOld
        ScanProgress.Failed.NoAnswer -> ScanStep.Failed.NoAnswer
        ScanProgress.Failed.NotStored -> ScanStep.Failed.NotStored
        ScanProgress.Failed.Blocked -> ScanStep.Failed.Blocked
    }
}
