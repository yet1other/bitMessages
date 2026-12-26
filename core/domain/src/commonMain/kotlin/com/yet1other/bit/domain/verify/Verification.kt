package com.yet1other.bit.domain.verify

import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

/**
 * Checking in person that a key belongs to who you think (ADR-013). Two ways: one phone scans the QR code of the other, and both people
 * compare a short check code; or both compare the safety number. Nothing here is ever logged.
 */
interface VerificationRepository {
    /**
     * What this phone shows to be scanned, a new one every 30 s while somebody collects. Only a code that was shown can be answered, so
     * [request] is silent for a phone that shows none.
     */
    val myCode: Flow<MyCode>

    /**
     * [text] was scanned. [expected]: the person the user is verifying, null when any code is welcome. Collect it as long as the user
     * waits: leaving ends the wait and the late answer of the other phone changes nothing. Ends after a [ScanStep.Over].
     */
    fun scan(text: String, expected: PeerId?): Flow<ScanStep>

    /**
     * The question to show now: somebody near scanned the code this phone shows. Null when there is none, also as soon as one is over (a minute, an
     * [answer], a block, no connection any more); then the next one follows. The screen must show the name and the fingerprint with the code.
     */
    val request: Flow<VerifyRequest?>

    /** [match]: the user saw the same code on the other phone. False when it could not be stored or is over; then nothing changed. */
    suspend fun answer(request: VerifyRequest, match: Boolean): Boolean

    /** The same on both phones. Null while this phone does not have their keys. Needs no connection. */
    fun safetyNumber(peer: PeerId): Flow<SafetyNumber?>

    /** The user compared the safety number: verified on this phone only. False when it could not be stored. */
    suspend fun confirmSafetyNumber(peer: PeerId): Boolean

    /** Takes it back, on this phone only. False when it could not be stored. */
    suspend fun unverify(peer: PeerId): Boolean

    /** Settings, "Verified peers", the newest first. */
    val verified: Flow<List<VerifiedPeer>>
}

/** [text]: what the QR code holds. [fingerprint]: yours, 8 groups of 4 hex. */
data class MyCode(val text: String, val fingerprint: List<String>) {
    override fun toString(): String = "MyCode(***)"
}

/** 2 groups of 4 hex, "A7F3 09C2". Computed on each phone, never sent. */
data class CheckCode(val groups: List<String>) {
    override fun toString(): String = "CheckCode(***)"
}

/** 12 groups of 5 digits. */
data class SafetyNumber(val groups: List<String>) {
    override fun toString(): String = "SafetyNumber(***)"
}

/** [fingerprint]: theirs, 8 groups of 4 hex. */
class VerifyRequest(val id: Long, val peer: Peer, val fingerprint: List<String>, val checkCode: CheckCode)

data class VerifiedPeer(val peer: Peer, val since: Instant)

sealed interface ScanStep {
    /** Show [checkCode] and wait for the other person. */
    data class Waiting(val peer: Peer, val checkCode: CheckCode) : ScanStep

    /** The last step. */
    sealed interface Over : ScanStep

    /** Both are verified on both phones. */
    data class Verified(val peer: Peer) : Over

    /** The other person saw a different code. Nobody is verified. */
    data class SawDifferentCode(val peer: Peer) : Over

    /** The code is of somebody else than expected: maybe not their phone. */
    data class OtherPerson(val peer: Peer) : Over

    enum class Failed : Over {
        /** Not a code of this app, or of a version this build cannot read. */
        NotACode,

        /** Your own code. */
        Yours,

        /** No direct connection to that phone: both have to be near, with Bluetooth on. */
        NotNear,

        /** The code was too old for the other phone: scan the one it shows now. */
        TooOld,

        /** The other person did not answer within a minute, or closed the page. */
        NoAnswer,
        NotStored,

        /** You blocked them. */
        Blocked,
    }
}
