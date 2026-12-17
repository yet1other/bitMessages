package com.yet1other.bit.messaging

import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.flow.StateFlow

/** What `:core:data` uses: send a text, see who is nearby. */
interface Messaging {
    /**
     * Peers with an Established Noise session over a Ready link (M2: reachable, "Nearby", lock icon; the peer
     * directory of M3 adds peers further away).
     */
    val nearby: StateFlow<Set<PeerId>>

    /**
     * Commits the message and its Outbox entry in one transaction (ADR-009); the UI shows it only after this
     * returns. Delivery continues in the background, also across restarts. [replyTo] quotes an earlier message
     * of the chat; the peer shows the quote only if it has that message.
     */
    suspend fun sendText(chatId: Long, text: String, replyTo: MessageId? = null): SendTextResult

    /**
     * Replaces this phone's reactions on [target] with [emoji] (empty removes them) and queues the whole set for the
     * chat's peer, in one transaction. A set not yet acked is superseded and never sent. Only a peer whose handshake
     * announced reactions is sent it; for any other it waits.
     */
    suspend fun setReactions(target: MessageId, emoji: List<String>): SetReactionsResult

    /**
     * Deletes messages, in one transaction. [forEveryone]: this phone's own messages of one chat only; the chat's
     * peer is sent a DELETE for those that may have reached it (one never sent is just cancelled), once its handshake
     * announced delete. Otherwise any messages, on this phone only.
     */
    suspend fun deleteMessages(ids: List<MessageId>, forEveryone: Boolean): DeleteMessagesResult

    /**
     * The chat is on screen: the peer is told it was read up to its newest message there (a read receipt), once
     * its handshake announced read receipts. Cheap to call on every change of the chat; nothing goes when the
     * mark did not move.
     */
    suspend fun markChatRead(chatId: Long)

    /** Peers typing to this phone now, among [nearby] (typing is told only over a direct link). */
    val typing: StateFlow<Set<PeerId>>

    /**
     * This phone's composer in [chatId] has text ([typing]) or was cleared. Cheap to call on every keystroke: the
     * chat's peer is sent a TYPING only over a direct link (never over a relay) and only when it announced typing,
     * at most once per 10 s while typing
     * goes on, and a stop only after a start the peer still shows (15 s). A sent message ends it at the peer: no
     * stop follows it, and the next start goes at once. Never stored or resent.
     */
    suspend fun setTyping(chatId: Long, typing: Boolean)

    /** The private chat with [peer] (created when missing). */
    suspend fun chatWith(peer: PeerId): Long
}

sealed interface SendTextResult {
    data class Committed(val id: MessageId) : SendTextResult
    data object NoSuchChat : SendTextResult
    data object Invalid : SendTextResult
}

sealed interface SetReactionsResult {
    data class Committed(val eventId: MessageId) : SetReactionsResult
    /** The same set as stored: nothing sent. */
    data object Unchanged : SetReactionsResult
    data object NoSuchMessage : SetReactionsResult
    /** More than [com.yet1other.bit.domain.chat.MessageReactions.MAX_PER_PERSON], a duplicate, or not an emoji. */
    data object Invalid : SetReactionsResult
}

/**
 * Starts and stops the whole stack (architecture §2.5). The calls run one after the other in the order they were made,
 * from any thread, so the last call wins: a [start] during a [stop] runs after it, a [stop] ends a start in progress.
 */
interface MeshRuntime {
    val mode: StateFlow<RuntimeMode>

    /**
     * Opens the vault, then builds and starts the stack. Without an identity (onboarding not done) it stops in
     * [RuntimeMode.NoIdentity] and may be started again later. Idempotent while running. After a [stop] it builds a
     * new stack: every session needs a new handshake, and the Outbox goes on where it was. Does nothing in
     * [RuntimeMode.Locked] and [RuntimeMode.Failed]: [stop] first.
     */
    fun start()

    /**
     * Ends scanning, advertising, every link and every session; [mode] is then [RuntimeMode.Stopped], from any mode.
     * Messages stay in the Outbox, and no text says Sending any more. Safe to repeat. The stop goes on when the caller
     * is cancelled.
     *
     * A link this phone made (as the central) gets up to 2 s to send what is queued and to say goodbye. A link the other
     * phone made ends at once: what is queued on it is not sent, and the neighbor is not told. Either way an unsent text
     * goes out after the next [start].
     *
     * Returns when every link is hung up, after 2.3 s at most plus what the database needs. The radio does not confirm the
     * end of the scan and of the GATT server, which may come a little later. So never take the return for a silent radio:
     * the wipe cuts the radio itself, first.
     */
    suspend fun stop()
}

/**
 * Modes of architecture §7.2 so far (Background and Wiping come with M8 and M9). [NoIdentity]: the vault or the
 * `identity` row is empty, so onboarding (C1) must run; the runtime never creates an identity (ADR-005).
 */
enum class RuntimeMode { Stopped, Starting, NoIdentity, Locked, Foreground, Failed }

sealed interface DeleteMessagesResult {
    /** [deleted] messages were removed from this phone (ids already gone are not counted). */
    data class Committed(val deleted: Int) : DeleteMessagesResult

    /** Delete for everyone named a message that is not this phone's own, or messages of more than one chat. */
    data object NotOwn : DeleteMessagesResult
}
