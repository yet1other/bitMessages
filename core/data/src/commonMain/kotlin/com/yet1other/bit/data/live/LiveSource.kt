package com.yet1other.bit.data.live

import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.flow.Flow

/**
 * The app's internal port between the Live area's storage ([DefaultLiveAreaRepository]) and the mesh. It stays in
 * `core:data`: `core:messaging` exposes an ordered `LiveStream` in its own types, and [MeshLiveSource] implements this
 * interface over it (`core:data` depends on `core:messaging`, so there is no cycle).
 *
 * What the repository expects from an implementation:
 * - [events] is ONE stream in arrival order. A message comes after the [LiveEvent.AreaChanged] that counts its
 *   sender, except when the sender has no Ready link any more or is not a neighbor: then it may not be counted. A
 *   peer leaves the count 10 s after its last Ready link closed; a link back within that gives no event.
 * - [events] carries only packets whose signature checked out against the sender's announced signing key, inside
 *   the 15-minute window, after dedup; never this phone's own broadcasts.
 * - A busy collector never holds up the mesh. At most 256 texts wait, 32 per sender; a new text over that is dropped
 *   and counted. [LiveEvent.AreaChanged] and [LiveEvent.Joined] are not dropped; past 256 waiting, the comings and
 *   goings of one peer between two texts are merged to their result. The adapter adds no buffer, `conflate` or
 *   `DROP_*`.
 * - [LiveRecording.start] collects [events] undispatched, so it is subscribed when it returns, before the mesh
 *   starts. That holds only if nothing between the hot source and the collect launches a coroutine: no `buffer`,
 *   `flowOn`, `channelFlow` or `shareIn` with a lazy start in the adapter (re-review R3). Plain `map`/`filter` over a
 *   `SharedFlow` are fine.
 *   `MeshLiveSourceTest.startReturnsSubscribedToTheStream` guards it.
 * - [broadcast] signs, stamps the send time and hands the message to every Ready link; true when at least one link
 *   took it. It can be false while the count is above 0: the count follows a lost link by 10 s.
 */
interface LiveSource {
    val events: Flow<LiveEvent>

    suspend fun broadcast(message: LiveOutgoing): Boolean
}

/**
 * Starts recording the Live area: what the [LiveSource] receives, the left-the-area lines and the retention sweep.
 * Started with the mesh runtime (`DefaultIdentityRepository`), so packets that arrive before any screen asks for
 * the Live area are kept. Subscribed to [LiveSource.events] when it returns. Idempotent.
 */
interface LiveRecording {
    fun start()
}

/** Who sent a Live packet, from their signed ANNOUNCE: [fingerprint] (16 B), the announced nickname and avatar (3 B). */
class LiveSender(val fingerprint: ByteArray, val nickname: String, val avatarSeed: Int? = null)

/** What the mesh reports, in arrival order. */
sealed interface LiveEvent {
    /** Other phones in the area now (phase 1: direct Ready links whose peer announced). [stopped]: the peer not counted any more because this phone's own mesh stopped; it did not go away. */
    data class AreaChanged(val inArea: Int, val stopped: PeerId? = null) : LiveEvent

    /** A packet from a peer. */
    sealed interface Received : LiveEvent {
        val sender: LiveSender
    }

    /** A LIVE_MESSAGE: [messageId] (16 B), text (≤ 500 B UTF-8), [replyTo] (16 B or null), the signed send time. */
    class Message(
        override val sender: LiveSender,
        val messageId: ByteArray,
        val text: String,
        val replyTo: ByteArray?,
        val sentAtMs: Long,
    ) : Received

    /** The first announce from [sender] after they were out of the area ("Alex joined the area"). */
    class Joined(override val sender: LiveSender) : Received
}

/** A LIVE_MESSAGE of this phone, to sign and broadcast. */
class LiveOutgoing(
    val messageId: ByteArray,
    val text: String,
    val replyTo: ByteArray?,
)
