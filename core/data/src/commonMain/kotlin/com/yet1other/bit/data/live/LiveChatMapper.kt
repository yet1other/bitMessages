package com.yet1other.bit.data.live

import com.yet1other.bit.common.bytes.toHex
import com.yet1other.bit.data.peer.peerOf
import com.yet1other.bit.data.peer.toDomain
import com.yet1other.bit.database.LiveDetails
import com.yet1other.bit.database.LiveEntries
import com.yet1other.bit.database.live.LiveKind
import com.yet1other.bit.database.live.LiveStatus
import com.yet1other.bit.domain.chat.ChatEntry
import com.yet1other.bit.domain.chat.ChatMessage
import com.yet1other.bit.domain.chat.ChatNote
import com.yet1other.bit.domain.chat.MessageDetails
import com.yet1other.bit.domain.chat.MessageKey
import com.yet1other.bit.domain.chat.QuotedMessage
import com.yet1other.bit.domain.peer.Peer
import kotlin.time.Instant
import com.yet1other.bit.transport.PeerId as TransportPeerId

/**
 * The rows as lines of a chat. A quote finds its message among these rows; else it says that the message is not here. A row in
 * [out] goes out now or went out, whatever its status says yet.
 */
internal fun List<LiveEntries>.toChatEntries(out: Set<MessageKey> = emptySet()): List<ChatEntry> {
    // Few people write many lines.
    val authors = HashMap<Triple<String, String?, Long?>, Peer>()
    fun authorOf(row: LiveEntries): Peer? = row.sender?.let { sender ->
        authors.getOrPut(Triple(sender.toHex(), row.sender_name, row.avatar_seed)) { row.author(sender) }
    }
    val messages = filter { it.kind == LiveKind.TEXT }.associateBy { it.message_id.toHex() }
    return mapNotNull { row ->
        val key = MessageKey(row.message_id.toHex())
        val at = Instant.fromEpochMilliseconds(row.sort_key)
        when (row.kind) {
            LiveKind.TEXT -> ChatMessage(
                key = key,
                text = row.body,
                mine = row.sender == null,
                status = null,
                at = at,
                replyTo = row.reply_to?.toHex()?.let { id ->
                    val quoted = messages[id]
                    QuotedMessage(MessageKey(id), quoted?.body, quoted?.let { it.sender == null }, author = quoted?.let(::authorOf))
                },
                author = authorOf(row),
                notSent = row.status == LiveStatus.NOT_SENT && key !in out,
            )
            LiveKind.SYSTEM -> when (row.body) {
                LiveKind.JOINED -> authorOf(row)?.let { ChatNote.Joined(key, at, it) }
                LiveKind.LEFT -> ChatNote.YouLeft(key, at)
                else -> null
            }
            else -> null
        }
    }
}

/**
 * The author as this phone knows them now, else as they were when the row was written (ADR-055 §7). Nickname and avatar
 * come from the same announce: a peer that chose no avatar does not get an older one from the row.
 */
private fun LiveEntries.author(fingerprint: ByteArray): Peer {
    val announced = peer_nickname != null
    return peerOf(
        id = TransportPeerId.of(fingerprint.copyOf(TransportPeerId.SIZE)).toDomain(),
        received = if (announced) peer_nickname else sender_name,
        seed = if (announced) peer_avatar_seed else avatar_seed,
        lastSeen = peer_last_seen,
        known = peer_user_wrote == 1L,
        verified = peer_verified,
        blocked = false, // the query leaves them out
    )
}

internal fun LiveDetails.toDomain(): MessageDetails = MessageDetails(
    sentAt = Instant.fromEpochMilliseconds(sent_at),
    receivedAt = received_at?.let(Instant::fromEpochMilliseconds),
    hops = hops?.toInt(),
    signedBy = sender?.toHex(),
)
