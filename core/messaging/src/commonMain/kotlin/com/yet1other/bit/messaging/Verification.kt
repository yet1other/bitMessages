package com.yet1other.bit.messaging

import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.flow.Flow

/** Checking in person whose keys these are (ADR-013): the exchange between two phones side by side, and the marks. Only this verifies somebody. */
interface Verification {
    /** What this phone shows while somebody collects; a new one every 30 s and as soon as one was used. Works without the mesh. */
    val codes: Flow<ShownCode>

    /** [text] was scanned; [expected] null = whoever it is. Ends after a [ScanProgress.Over]; leaving it ends the wait. One at a time: a new one ends the last. */
    fun scan(text: String, expected: PeerId?): Flow<ScanProgress>

    /**
     * The first peer that scanned [codes] and waits for the user, null while there is none. As soon as it is over (answered and stored, a minute, a
     * block, a new scan of the same peer, a stop of the mesh) comes the next one or null. Its check code is slow to make: not on the main thread.
     */
    val question: Flow<VerifyQuestion?>

    /** False: over, or not stored. Then the mark is as it was, and what is not over can be answered again. */
    suspend fun answer(questionId: Long, match: Boolean): Boolean

    /** The user compared the safety number of the keys with [fingerprint], the whole one. False: not stored, blocked, or other keys by now. */
    suspend fun confirm(peer: PeerId, fingerprint: ByteArray): Boolean

    /** False when it was not stored. */
    suspend fun unverify(peer: PeerId): Boolean
}

/** [fingerprint]: 8 groups, of this phone. */
class ShownCode(val text: String, val fingerprint: List<String>)

/** [fingerprint] (8 groups) and [checkCode] (2) are of the keys that [peer] proved in its session. */
class VerifyQuestion(val id: Long, val peer: PeerId, val fingerprint: List<String>, val checkCode: List<String>)

sealed interface ScanProgress {
    class Waiting(val peer: PeerId, val checkCode: List<String>) : ScanProgress

    sealed interface Over : ScanProgress

    /** Stored here, after the other phone stored it. */
    data class Verified(val peer: PeerId) : Over
    data class SawDifferentCode(val peer: PeerId) : Over

    /** The code is of [peer], not of the expected one, or its keys are not those of the session with it. */
    data class OtherPerson(val peer: PeerId) : Over
    enum class Failed : Over { NotACode, Yours, NotNear, TooOld, NoAnswer, NotStored, Blocked }
}
