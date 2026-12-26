package com.yet1other.bit.feature.tab.settings

import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.verify.MyCode
import com.yet1other.bit.domain.verify.SafetyNumber
import com.yet1other.bit.domain.verify.ScanStep
import com.yet1other.bit.domain.verify.VerificationRepository
import com.yet1other.bit.domain.verify.VerifiedPeer
import com.yet1other.bit.domain.verify.VerifyRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.time.Instant

internal class FakeVerified(vararg peers: Pair<Long, String>) : VerificationRepository {
    override val verified = MutableStateFlow(peers.map { (id, nickname) -> VerifiedPeer(person(id, nickname), Since) })

    val codes = MutableSharedFlow<MyCode>()

    /** How many show the code of this phone now. */
    val showing: Int get() = codes.subscriptionCount.value
    override val myCode: Flow<MyCode> = codes

    override val request = MutableStateFlow<VerifyRequest?>(null)

    override fun scan(text: String, expected: PeerId?): Flow<ScanStep> = emptyFlow()
    override suspend fun answer(request: VerifyRequest, match: Boolean): Boolean = true
    override fun safetyNumber(peer: PeerId): Flow<SafetyNumber?> = emptyFlow()
    override suspend fun confirmSafetyNumber(peer: PeerId): Boolean = true
    override suspend fun unverify(peer: PeerId): Boolean = true

    /** Verified before the block: the mark stays stored. */
    fun andBlocked(id: Long, nickname: String): FakeVerified = apply {
        verified.value += VerifiedPeer(person(id, nickname).copy(blocked = true), Since)
    }

    companion object {
        val Since = Instant.parse("2026-12-26T12:00:00Z")

        fun person(id: Long, nickname: String) = Peer(
            PeerId(id shl 48), nickname, Avatar.Shape(0, 0), verified = true, favorite = false, blocked = false, lastSeen = null, known = true,
        )
    }
}
