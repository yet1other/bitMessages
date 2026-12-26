package com.yet1other.bit.feature.profile.page.verify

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
import kotlinx.coroutines.flow.transformWhile

internal class FakeVerification : VerificationRepository {
    /** Every text that was scanned, and for whom. */
    val scanned = mutableListOf<Pair<String, PeerId?>>()
    val steps = MutableSharedFlow<ScanStep>()
    val codes = MutableSharedFlow<MyCode>()
    val number = MutableSharedFlow<SafetyNumber?>()
    val asked = MutableStateFlow<VerifyRequest?>(null)
    val answers = mutableListOf<Pair<Long, Boolean>>()
    val confirmed = mutableListOf<PeerId>()
    val unverified = mutableListOf<PeerId>()
    var stored = true

    /** How many wait for an answer to a scan now. */
    val waiting: Int get() = steps.subscriptionCount.value

    /** How many show the code of this phone now. */
    val showing: Int get() = codes.subscriptionCount.value

    override val myCode: Flow<MyCode> = codes

    override fun scan(text: String, expected: PeerId?): Flow<ScanStep> {
        scanned += text to expected
        return steps.transformWhile { emit(it); it !is ScanStep.Over }
    }

    override val request: Flow<VerifyRequest?> = asked

    override suspend fun answer(request: VerifyRequest, match: Boolean): Boolean {
        answers += request.id to match
        asked.value = null
        return stored
    }

    override fun safetyNumber(peer: PeerId): Flow<SafetyNumber?> = number

    override suspend fun confirmSafetyNumber(peer: PeerId): Boolean {
        confirmed += peer
        return stored
    }

    override suspend fun unverify(peer: PeerId): Boolean {
        unverified += peer
        return stored
    }

    override val verified: Flow<List<VerifiedPeer>> = emptyFlow()
}
