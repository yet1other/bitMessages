package com.yet1other.bit.messaging

import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.flow.SharedFlow

/**
 * The public Live area over direct links (M3 phase 1, ADR-011): what the phones in the area send, and a broadcast to
 * them. Signed, not encrypted; never in the Outbox, no delivery status. It lives as long as the process: one stream
 * over every run of the [MeshRuntime]. `:core:data` adapts it to its `LiveSource`.
 */
interface LiveStream {
    /**
     * One stream in arrival order. It carries only packets that passed every check of the mesh: the signature by the
     * announced key, the 15 min window, the dedup; never our own.
     *
     * A busy collector never holds up the mesh: events wait for it in one bounded queue. At most 256 texts wait, at
     * most 32 of one sender; a new text over that is dropped and counted (`Diagnostics.liveTextsDropped`), which a Live
     * text allows (no retry, ADR-011). [LiveStreamEvent.AreaChanged] and [LiveStreamEvent.Joined] are never dropped.
     * Only when more than 256 comings and goings wait are those of one peer between two texts merged to their result,
     * and the counts still fit each other. Not replayed: collect it before [MeshRuntime.start], undispatched, with
     * nothing in between that launches (`buffer`, `flowOn`, `shareIn`); events without a collector are lost.
     */
    val events: SharedFlow<LiveStreamEvent>

    /**
     * Signs a message and queues it on every Ready link. False when no link took it or the runtime does not run: it is
     * not sent later. The mesh stamps the signed send time. [messageId] and [replyTo] are 16 B, [text] is 1..500 B of
     * UTF-8 (`LiveText.normalize`); anything else throws [IllegalArgumentException].
     */
    suspend fun broadcast(messageId: ByteArray, text: String, replyTo: ByteArray? = null): Boolean
}

sealed interface LiveStreamEvent {
    /**
     * Peers in the area now. A peer enters with its first verified announce or text while it has a Ready link, and
     * leaves 10 s after its last Ready link closed, or at once when the runtime stops. A link back within that keeps it counted, with no event and before
     * any new announce. So 0 follows the loss of the last link by 10 s, and [LiveStream.broadcast] can already fail.
     * [stopped]: the peer that is not counted any more because this phone's own mesh stopped, not because it went away.
     */
    data class AreaChanged(val inArea: Int, val stopped: PeerId? = null) : LiveStreamEvent

    /** The first announce of [sender] since it was out of the area, after the [AreaChanged] that counts it. */
    class Joined(val sender: LiveSender) : LiveStreamEvent

    /**
     * A LIVE_MESSAGE, after the [AreaChanged] that counts its sender. Except when the sender has no Ready link any more
     * (its packet waited while the link closed) or is not a neighbor: then the sender may not be counted. [sentAtMs] is
     * the signed send time, by the sender's clock.
     */
    class Message(
        val sender: LiveSender,
        val messageId: ByteArray,
        val text: String,
        val replyTo: ByteArray?,
        val sentAtMs: Long,
    ) : LiveStreamEvent
}

/**
 * From the sender's signed ANNOUNCE: [fingerprint] is the 16 bytes people see (ADR-018), [avatarSeed] the 3 bytes of
 * their avatar, unchecked, or null when the announce names none (ADR-055 §4).
 */
class LiveSender(val peer: PeerId, val fingerprint: ByteArray, val nickname: String, val avatarSeed: Int?)
