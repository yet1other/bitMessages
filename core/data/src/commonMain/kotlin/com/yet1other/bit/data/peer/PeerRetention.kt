package com.yet1other.bit.data.peer

import com.yet1other.bit.database.peer.PeerDao
import com.yet1other.bit.database.setting.SettingDao
import com.yet1other.bit.domain.peer.Peer
import com.yet1other.bit.messaging.Messaging
import com.yet1other.bit.transport.PeerId
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.first

/**
 * Strangers go (ADR-055 §7.6). Every session stores a peer and a chat, so without this everybody who was ever near would stay.
 * A peer goes with its chat [KEEP_MS] after it was last seen, when the user never touched that chat (`chat.touched`), it is not
 * [Messaging.connected], and it does not [staysForGood]. Who comes back later is new.
 */
@Inject
internal class PeerRetention(
    private val peers: PeerDao,
    private val messaging: Messaging,
    private val settings: SettingDao,
) {
    suspend fun sweep(nowMs: Long, stays: (Peer) -> Boolean = Peer::staysForGood): Int {
        val first = settings.value(LAST_KEY).first() == null
        if (!steady(nowMs)) settings.put(WAIT_KEY, "$WAIT_DAYS@${nowMs / DAY_MS}")
        // After the wait, so that a kill in between sees the jump again.
        settings.put(LAST_KEY, nowMs.toString())
        if (waits(nowMs) || first) return 0
        // A session made from now on marks its peer as seen, so the DAO's transaction does not take that one either.
        val connected = messaging.connected
        return peers.deleteUntouched(seenBeforeMs = nowMs - KEEP_MS) { row ->
            val id = PeerId.of(row.peer_id)
            id in connected || stays(row.toDomain(id.toDomain()))
        }
    }

    /**
     * After the update that brought `chat.touched`, and after every jump of the clock ([steady]), nobody goes for 30 days: until then a
     * `last_seen` from before says nothing. It counts
     * the sweeps on a later day than the last one counted, so days on which the app never ran do not count. A clock that went back
     * counts nothing; when it is more than [STEADY_MS] behind the last day counted, that day was wrong, and the wait starts anew.
     * Only a clock that jumps ahead again and again, and never back, could end it early.
     */
    private suspend fun waits(nowMs: Long): Boolean {
        val stored = settings.value(WAIT_KEY).first() ?: return false
        val (left, last) = waitOf(stored)
        if (left == 0) return false
        val today = nowMs / DAY_MS
        if (last != null && today in last - STEADY_MS / DAY_MS..last) return true
        val now = if (last == null) left else if (today > last) left - 1 else WAIT_DAYS
        settings.put(WAIT_KEY, "$now@$today")
        return now > 0
    }

    /** The days left and the last day counted. What cannot be read is a wait from the start, never one that is over. */
    private fun waitOf(stored: String): Pair<Int, Long?> {
        val left = stored.substringBefore('@').toIntOrNull()?.takeIf { it in 0..WAIT_DAYS }
        val last = stored.substringAfter('@', "").toLongOrNull()
        return if (left == null || last == null) WAIT_DAYS to null else left to last
    }

    /**
     * Whether the clock moved by at most [STEADY_MS], forward or back, since the last sweep. More is a jump: the clock was wrong before
     * or is wrong now, and `last_seen` cannot be compared with it, however long it then stays. A phone that was off as long looks the
     * same. So does a stored time that cannot be read. The first sweep of all has nothing to compare: there is nobody from before.
     */
    private suspend fun steady(nowMs: Long): Boolean {
        val stored = settings.value(LAST_KEY).first() ?: return true
        val last = stored.toLongOrNull() ?: return false
        return last in nowMs - STEADY_MS..nowMs + STEADY_MS
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000
        const val KEEP_MS = 30 * DAY_MS
        const val STEADY_MS = 2 * DAY_MS

        /** 31 changes of the day take more than 30 days. */
        private const val WAIT_DAYS = 31

        /** When the last sweep was, epoch ms. */
        const val LAST_KEY = "stranger_sweep_last"

        /** "days left" or "days left@the last day counted", days since 1970. Written first by that migration. */
        const val WAIT_KEY = "stranger_sweep_wait"
    }
}

/**
 * The peers that are never swept, whatever happened or did not happen in their chat: a key the user compared, a contact, and a
 * blocked peer, whose block would else end after 30 days. A handshake is not "verified": nearly everybody made one. Whoever adds
 * another mark of the user to [Peer] decides here too.
 */
internal fun Peer.staysForGood(): Boolean = verified || favorite || blocked
