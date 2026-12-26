package com.yet1other.bit.messaging.live

import com.yet1other.bit.database.chat.ChatDao
import com.yet1other.bit.database.verify.VerifyDao
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The peers the user has a relationship with (`AnnounceGate.isKnownPeer`, Ruslan's rule), mirrored in memory: the
 * mesh asks on its own coroutine. Two sources: a private chat where the user sent a message
 * (a mark on the chat, so it stays when the messages are deleted), and a peer the user verified (ADR-013). Never a source: a `peer` row or
 * a chat row (every session makes both), an announce, an incoming message.
 */
internal class KnownPeers(private val chats: ChatDao, private val verified: VerifyDao) {
    private val peers = MutableStateFlow<Set<PeerId>>(emptySet())
    private val verifiedPeers = MutableStateFlow<Set<PeerId>>(emptySet())

    operator fun contains(peer: PeerId): Boolean = peer in peers.value || peer in verifiedPeers.value

    /** The user just sent [peer] a message. */
    fun add(peer: PeerId) {
        if (peer !in peers.value) peers.update { it + peer }
    }

    /** The user just verified [peer], or took it back: one they never wrote to is not known any more then. */
    fun setVerified(peer: PeerId, verified: Boolean) = verifiedPeers.update { if (verified) it + peer else it - peer }

    /** Reads the stored marks, once per run. */
    suspend fun load() {
        chats.peersUserWroteTo().forEach { add(PeerId.of(it)) }
        verified.ids().forEach { setVerified(PeerId.of(it), true) }
    }
}
