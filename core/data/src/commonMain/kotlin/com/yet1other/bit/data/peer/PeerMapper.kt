package com.yet1other.bit.data.peer

import com.yet1other.bit.crypto.DefaultAvatar
import com.yet1other.bit.database.PeersByIds
import com.yet1other.bit.domain.identity.Nickname
import com.yet1other.bit.domain.peer.Avatar
import com.yet1other.bit.domain.peer.AvatarSeed
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.domain.peer.PeerId
import kotlin.time.Instant
import com.yet1other.bit.transport.PeerId as TransportPeerId

// The two PeerIds hold the same 8 bytes; these are the only functions that convert them (ADR-055 §1).

internal fun TransportPeerId.toDomain(): PeerId = PeerId(value)

internal fun PeerId.toTransport(): TransportPeerId = TransportPeerId(value)

/** The peer [id] over its row; null when this phone stored nothing of them. [blocked]: for that case, somebody without a row can be blocked too. */
internal fun PeersByIds?.toDomain(id: PeerId, blocked: Boolean = false): Peer =
    peerOf(id, this?.nickname, this?.avatar_seed, lastSeen = this?.last_seen, known = this?.user_wrote == true, blocked = this?.blocked ?: blocked, verified = this?.verified == true)

/** [received] and [seed] as the announce had them. */
internal fun peerOf(id: PeerId, received: String?, seed: Long?, lastSeen: Long?, known: Boolean, blocked: Boolean, verified: Boolean): Peer {
    val nickname = received?.let(Nickname::shown)
    return Peer(
        id = id,
        nickname = nickname,
        avatar = avatarOf(id, seed, nickname),
        verified = verified,
        // Not stored yet.
        favorite = false,
        blocked = blocked,
        lastSeen = lastSeen?.let(Instant::fromEpochMilliseconds),
        known = known,
    )
}

/** What this build can draw of the received [seed], else the default of the key. [nickname]: the one shown. */
internal fun avatarOf(id: PeerId, seed: Long?, nickname: String?): Avatar =
    seed?.takeIf { it in 0..0xFF_FFFF }?.let { AvatarSeed(it.toInt()).avatarOrNull(nickname) }
        ?: checkNotNull(AvatarSeed(DefaultAvatar.seed(id.value)).avatarOrNull(nickname)) { "the default avatar is always a shape" }
