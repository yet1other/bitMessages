package com.yet1other.bit.feature.verify

import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.domain.peer.PeerName

/** Who is being verified. Never the name alone: anybody can choose the same one, so the start of the fingerprint goes with it (ADR-013). */
data class PersonToVerify(
    val name: PeerName,
    /** Null until it is known. */
    val avatar: Avatar?,
    /** The first 2 groups, "7C41", "E0B2". */
    val fingerprintStart: List<String>,
) {
    val initial: String
        get() = name.initial

    override fun toString(): String = "PersonToVerify(***)"
}

/** The id is the start of the fingerprint. */
fun Peer.toVerify(): PersonToVerify = PersonToVerify(name, avatar, id.fingerprintStart)

/** Before the peer is read. */
fun PeerId.toVerify(): PersonToVerify = PersonToVerify(PeerName(nickname = null, code = code), avatar = null, fingerprintStart)

private val PeerId.fingerprintStart: List<String>
    get() = value.toULong().toString(16).padStart(16, '0').uppercase().chunked(4).take(2)
