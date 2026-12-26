package com.yet1other.bit.feature.chat

import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.peer.BlockedPeer
import com.yet1other.bit.domain.peer.PeerId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** [onChange]: what a stored change does to the test's chat. [stores] false: the phone is full. */
internal class TestBlocks(var stores: Boolean = true, var onChange: (PeerId, on: Boolean) -> Unit = { _, _ -> }) : BlockRepository {
    val asked = mutableListOf<Pair<PeerId, Boolean>>()

    /** Holds [block] and [unblock] after the change is stored and shown, as a database whose flow is faster than its caller. */
    var gate: CompletableDeferred<Unit>? = null

    override val blocked: Flow<List<BlockedPeer>> = emptyFlow()
    override suspend fun block(id: PeerId): Boolean = set(id, on = true).also { gate?.await() }
    override suspend fun unblock(id: PeerId): Boolean = set(id, on = false).also { gate?.await() }

    private fun set(id: PeerId, on: Boolean): Boolean {
        asked += id to on
        if (stores) onChange(id, on)
        return stores
    }
}
