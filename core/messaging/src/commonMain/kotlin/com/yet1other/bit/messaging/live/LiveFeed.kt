package com.yet1other.bit.messaging.live

import com.yet1other.bit.crypto.Fingerprint
import com.yet1other.bit.mesh.BroadcastResult
import com.yet1other.bit.mesh.MeshRouter
import com.yet1other.bit.mesh.ReceivedBroadcast
import com.yet1other.bit.mesh.wire.Announce
import com.yet1other.bit.mesh.wire.LiveMessage
import com.yet1other.bit.messaging.LiveSender
import com.yet1other.bit.messaging.LiveStream
import com.yet1other.bit.messaging.LiveStreamEvent
import com.yet1other.bit.transport.LinkId
import com.yet1other.bit.transport.LinkInfo
import com.yet1other.bit.transport.PeerId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/**
 * [LiveStream] over the verified broadcasts of the mesh. Two flows feed it, the broadcasts and the Ready links. Both
 * only put into [queue], under [turn], which is never held across a wait: the mesh must not wait for the collectors of
 * [events], or every link stops (review 1.3, finding 1). One pump takes from the queue and emits, so the stream has one
 * order. Every broadcast first reads the Ready links as they are now: the links flow is conflated and may be collected
 * later than a packet of a new link.
 *
 * A peer left the area only once it had no Ready link for [LEFT_AFTER_MS]: a duplicate link that closes, or a short
 * loss, is not shown.
 */
internal class LiveFeed : LiveStream {
    private class Run(val mesh: MeshRouter, val dispatcher: CoroutineDispatcher)

    /** No buffer and no replay: [MutableSharedFlow.emit] waits for the collectors. */
    private val mutableEvents = MutableSharedFlow<LiveStreamEvent>()
    override val events: SharedFlow<LiveStreamEvent> = mutableEvents.asSharedFlow()

    /** For tests: how many collect [events]. */
    internal val subscriptions: StateFlow<Int> get() = mutableEvents.subscriptionCount

    private val turn = Mutex()
    private val inArea = HashSet<PeerId>()

    /** Peers of [inArea] without a Ready link, each with the timer that ends its grace. */
    private val leaving = HashMap<PeerId, Job>()
    private val queue = LiveQueue()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Texts dropped because the collectors were too far behind. */
    @Volatile
    var textsDropped = 0L
        private set

    @Volatile private var run: Run? = null
    private var pump: Job? = null

    /**
     * Subscribed to [mesh] and [ready] when it returns, so nothing that comes after is missed. [scope] is the run's;
     * the pump runs in [process], so what still waits at a [stop] reaches the collectors after it.
     */
    fun start(
        scope: CoroutineScope,
        dispatcher: CoroutineDispatcher,
        mesh: MeshRouter,
        ready: StateFlow<Map<LinkId, LinkInfo>>,
        process: CoroutineScope = scope,
    ) {
        run = Run(mesh, dispatcher)
        scope.launch(dispatcher, CoroutineStart.UNDISPATCHED) {
            mesh.broadcasts.collect { change { received(it, ready, scope) } }
        }
        scope.launch(dispatcher, CoroutineStart.UNDISPATCHED) {
            ready.collect { change { links(ready, scope) } }
        }
        if (pump?.isActive != true) pump = process.launch(dispatcher) {
            for (signal in wake) {
                while (true) {
                    val events = turn.withLock { queue.next() } ?: break
                    events.forEach { mutableEvents.emit(it) }
                }
            }
        }
    }

    /**
     * The run is over, its scope cancelled and joined: everyone leaves the area now, with no grace. Never waits for the
     * collectors.
     */
    suspend fun stop() {
        run = null
        change {
            leaving.clear() // their timers ended with the scope
            inArea.forEach { queue.left(it, stopped = true) }
            inArea.clear()
        }
    }

    override suspend fun broadcast(messageId: ByteArray, text: String, replyTo: ByteArray?): Boolean {
        val message = LiveMessage(messageId, text, replyTo)
        val run = run ?: return false
        return withContext(run.dispatcher) { run.mesh.broadcast(message) is BroadcastResult.Sent }
    }

    private suspend inline fun <T> change(block: () -> T): T {
        val result = turn.withLock { block().also { textsDropped = queue.dropped } }
        wake.trySend(Unit)
        return result
    }

    private fun received(broadcast: ReceivedBroadcast, ready: StateFlow<Map<LinkId, LinkInfo>>, scope: CoroutineScope) {
        links(ready, scope)
        val announce = when (broadcast) {
            is ReceivedBroadcast.AnnounceReceived -> broadcast.announce
            is ReceivedBroadcast.LiveReceived -> broadcast.author
        }
        val sender = senderOf(broadcast.sender, announce)
        // A live message counts its sender too: the mesh verified it with the announce it keeps for that peer.
        if (broadcast.sender in near(ready) && inArea.add(broadcast.sender)) {
            queue.came(sender)
        }
        if (broadcast is ReceivedBroadcast.LiveReceived) {
            val message = broadcast.message
            queue.text(
                LiveStreamEvent.Message(sender, message.messageId, message.text, message.replyTo, broadcast.sentAtEpochMs),
            )
        }
    }

    private fun near(ready: StateFlow<Map<LinkId, LinkInfo>>): Set<PeerId> = ready.value.values.mapTo(HashSet()) { it.neighborHint }

    /** Starts the grace of peers that lost their last Ready link and ends it for those that have one again. */
    private fun links(ready: StateFlow<Map<LinkId, LinkInfo>>, scope: CoroutineScope) {
        val near = near(ready)
        for (peer in inArea) {
            if (peer in near) {
                leaving.remove(peer)?.cancel()
            } else if (peer !in leaving) {
                leaving[peer] = scope.launch(run!!.dispatcher) {
                    val timer = coroutineContext.job
                    // Again if a link is back now: [links] then cancels this, unless the conflated flow misses that link.
                    do delay(LEFT_AFTER_MS) while (!change { left(peer, timer, ready) })
                }
            }
        }
    }

    /** True when [timer] has nothing more to do. */
    private fun left(peer: PeerId, timer: Job, ready: StateFlow<Map<LinkId, LinkInfo>>): Boolean {
        if (leaving[peer] !== timer) return true // cancelled while it waited for its turn
        if (peer in near(ready)) return false
        leaving.remove(peer)
        inArea.remove(peer)
        queue.left(peer)
        return true
    }

    private fun senderOf(peer: PeerId, announce: Announce) = LiveSender(
        peer = peer,
        fingerprint = Fingerprint.of(announce.noiseStaticKey, announce.signingKey).copyOf(Fingerprint.SHOWN_SIZE),
        nickname = announce.nickname,
        avatarSeed = announce.avatarSeed,
    )

    companion object {
        /** How long a peer without a Ready link still counts as in the area. */
        const val LEFT_AFTER_MS = 10_000L
    }
}
