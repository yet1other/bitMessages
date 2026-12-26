package com.yet1other.bit.data.peer

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.data.storage.shown
import com.yet1other.bit.database.block.BlockDao
import com.yet1other.bit.domain.peer.BlockRepository
import com.yet1other.bit.domain.peer.BlockedPeer
import com.yet1other.bit.domain.peer.PeerId
import com.yet1other.bit.messaging.PeerBlocks
import com.yet1other.bit.transport.PeerId as TransportPeerId
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlin.time.Instant

/** The list is read from the rows; a block goes through messaging, which has the set in memory and ends what is under way (ADR-060). */
@Inject
internal class DefaultBlockRepository(
    private val blocks: BlockDao,
    private val messaging: PeerBlocks,
    private val dispatchers: AppDispatchers,
) : BlockRepository {

    // As they are known now; without a peer row by the name they had when they were blocked.
    override val blocked: Flow<List<BlockedPeer>> = blocks.blocked().map { rows ->
        rows.map { row ->
            val id = TransportPeerId.of(row.peer_id).toDomain()
            BlockedPeer(
                peerOf(id, row.nickname, row.avatar_seed, row.last_seen, known = row.user_wrote, blocked = true, verified = row.verified),
                since = Instant.fromEpochMilliseconds(row.since),
            )
        }
    }.distinctUntilChanged().flowOn(dispatchers.default).shown("read the blocked peers")

    override suspend fun block(id: PeerId): Boolean = messaging.block(id.toTransport())

    override suspend fun unblock(id: PeerId): Boolean = messaging.unblock(id.toTransport())
}
