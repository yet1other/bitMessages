package com.yet1other.bit.data.peer

import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.data.storage.shown
import com.yet1other.bit.database.peer.PeerDao
import com.yet1other.bit.domain.chat.ChatId
import com.yet1other.bit.domain.peer.PeopleRepository
import com.yet1other.bit.domain.peer.Person
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.transport.PeerId
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** The People tab over the `peer` rows, one query. Passes on only what changed, mapped off the main thread, as [DefaultPeerRepository]. */
@Inject
internal class DefaultPeopleRepository(
    private val peers: PeerDao,
    private val messaging: Messaging,
    private val dispatchers: AppDispatchers,
) : PeopleRepository {

    // The rows come after every write to a peer or a chat, in no fixed order: compared by peer.
    override val people: Flow<List<Person>> = combine(peers.people(), messaging.nearby) { rows, nearby ->
        rows.associate { row ->
            val id = PeerId.of(row.peer_id)
            val peer = peerOf(id.toDomain(), row.nickname, row.avatar_seed, row.last_seen, known = row.user_wrote == 1L, blocked = row.blocked, verified = row.verified)
            id to Person(peer, ChatId(row.chat_id), nearby = id in nearby)
        }
    }.distinctUntilChanged().map { it.values.toList() }.flowOn(dispatchers.default).shown("read the people")
}
