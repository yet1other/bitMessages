package com.yet1other.bit.messaging.live

import com.yet1other.bit.messaging.LiveSender
import com.yet1other.bit.messaging.LiveStreamEvent
import com.yet1other.bit.transport.PeerId

/**
 * What waits for the collectors of the Live stream, in arrival order and bounded, so the mesh never waits for them.
 *
 * - Texts: at most [maxTexts], at most [maxPerSender] of one sender. Over a cap the new text is dropped and counted.
 * - Peers that came or left are never dropped. Past [maxArea] of them waiting, what happened to one peer between two
 *   texts is merged to its result: a peer that came and left again goes, one that left and came back stays counted.
 *   Then each stretch between two texts holds no more than the peers present at its two ends.
 *
 * The area count is made when an event is taken ([next]), so it always fits what the collector saw before. Not
 * thread-safe.
 */
internal class LiveQueue(
    private val maxTexts: Int = 256,
    private val maxPerSender: Int = 32,
    private val maxArea: Int = 256,
) {
    private sealed interface Item
    private class Text(val message: LiveStreamEvent.Message) : Item

    /** [sender] null: the peer left, or this phone's mesh [stopped]. */
    private class Change(val peer: PeerId, val sender: LiveSender?, val stopped: Boolean = false) : Item

    private var items = ArrayDeque<Item>()
    private val textsOf = HashMap<PeerId, Int>()
    private var texts = 0

    /** The peers in the area by the events taken so far. */
    private val shown = HashSet<PeerId>()

    /** Texts dropped over a cap. */
    var dropped = 0L
        private set

    val size: Int get() = items.size

    fun came(sender: LiveSender) = change(Change(sender.peer, sender))

    fun left(peer: PeerId, stopped: Boolean = false) = change(Change(peer, null, stopped))

    fun text(message: LiveStreamEvent.Message) {
        val waiting = textsOf[message.sender.peer] ?: 0
        if (texts >= maxTexts || waiting >= maxPerSender) {
            dropped++
            return
        }
        textsOf[message.sender.peer] = waiting + 1
        texts++
        items += Text(message)
    }

    /** Takes the oldest entry as the events it stands for, or null when nothing waits. */
    fun next(): List<LiveStreamEvent>? {
        while (true) {
            when (val item = items.removeFirstOrNull() ?: return null) {
                is Text -> {
                    val peer = item.message.sender.peer
                    val left = textsOf.getValue(peer) - 1
                    if (left == 0) textsOf.remove(peer) else textsOf[peer] = left
                    texts--
                    return listOf(item.message)
                }
                is Change -> {
                    val changed = if (item.sender != null) shown.add(item.peer) else shown.remove(item.peer)
                    if (changed) {
                        return listOfNotNull(
                            LiveStreamEvent.AreaChanged(shown.size, item.peer.takeIf { item.stopped }),
                            item.sender?.let(LiveStreamEvent::Joined),
                        )
                    }
                }
            }
        }
    }

    private fun change(change: Change) {
        items += change
        if (items.size - texts > maxArea) merge()
    }

    private fun merge() {
        val present = HashSet(shown)
        val kept = ArrayDeque<Item>()
        val stretch = LinkedHashMap<PeerId, Change>() // the last change of each peer, in order
        fun endStretch() {
            for (change in stretch.values) {
                val changed = if (change.sender != null) present.add(change.peer) else present.remove(change.peer)
                if (changed) kept += change
            }
            stretch.clear()
        }
        for (item in items) {
            when (item) {
                is Text -> {
                    endStretch()
                    kept += item
                }
                is Change -> {
                    stretch.remove(item.peer)
                    stretch[item.peer] = item
                }
            }
        }
        endStretch()
        items = kept
    }
}
