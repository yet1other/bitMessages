package com.yet1other.bit.messaging.block

import com.yet1other.bit.database.block.BlockDao
import com.yet1other.bit.database.block.BlockEnds
import com.yet1other.bit.protocol.SessionLayer
import com.yet1other.bit.protocol.SessionSendResult
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The one owner of the set of blocked peers in memory (ADR-060), for whoever asks on a coroutine of its own and cannot wait for the database. It never
 * lacks a peer that the table has: a block is here before the row and an unblock after it. The transactions that store ask the table itself.
 */
internal class Blocks(private val rows: BlockDao) {
    /** [load], [block] and [unblock] one at a time: each is a change of the table and of the memory. Taken inside the runtime's lock of the Outbox. */
    private val lock = Mutex()
    private val mutablePeers = MutableStateFlow<Set<PeerId>>(emptySet())
    val peers: StateFlow<Set<PeerId>> = mutablePeers.asStateFlow()

    operator fun contains(peer: PeerId): Boolean = peer in mutablePeers.value

    /** Once per run, before a packet is handled. */
    suspend fun load() = lock.withLock {
        mutablePeers.value = rows.ids().mapTo(HashSet()) { PeerId.of(it) }
    }

    /** Throws when it was not stored: then [peer] is as before. */
    suspend fun block(peer: PeerId, nowMs: Long): BlockEnds = lock.withLock {
        val before = peer in this
        mutablePeers.update { it + peer }
        var stored = before
        try {
            rows.block(peer.toBytes(), nowMs).also { stored = true }
        } finally {
            if (!stored) mutablePeers.update { it - peer }
        }
    }

    /** Throws when it was not stored: then [peer] is still blocked. */
    suspend fun unblock(peer: PeerId) = lock.withLock {
        rows.unblock(peer.toBytes())
        mutablePeers.update { it - peer }
    }
}

/** Nothing of this phone goes to a blocked peer, as if there were no session: no ack, read mark or typing either. The session itself stays. */
internal class SessionPastBlocks(private val session: SessionLayer, private val blocks: Blocks) : SessionLayer by session {
    override suspend fun send(peer: PeerId, inner: ByteArray): SessionSendResult =
        if (peer in blocks) SessionSendResult.NoSession else session.send(peer, inner)

    override suspend fun sendBound(to: PeerId, inner: ByteArray): SessionSendResult =
        if (to in blocks) SessionSendResult.NoSession else session.sendBound(to, inner)
}
