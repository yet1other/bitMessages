package com.yet1other.bit.feature.tab.settings

import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.peer.BlockedPeer
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Instant

internal class FakeBlocks(vararg peers: Pair<Long, String>) : BlockRepository {
    private val known = peers.associate { (id, nickname) ->
        PeerId(id shl 48) to Peer(
            PeerId(id shl 48), nickname, Avatar.Shape(0, 0), verified = false, favorite = false, blocked = true, lastSeen = null, known = true,
        )
    }

    /** No room left on the phone. */
    var full = false
    override val blocked = MutableStateFlow(known.values.map { BlockedPeer(it, Since) })

    override suspend fun block(id: PeerId): Boolean {
        if (!full) blocked.value = listOf(BlockedPeer(known.getValue(id), Since)) + blocked.value.filterNot { it.peer.id == id }
        return !full
    }

    override suspend fun unblock(id: PeerId): Boolean {
        if (!full) blocked.value = blocked.value.filterNot { it.peer.id == id }
        return !full
    }

    companion object {
        val Since = Instant.parse("2026-12-25T12:00:00Z")
    }
}
