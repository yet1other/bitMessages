package com.yet1other.bit.database.chat

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.ChatById
import com.yet1other.bit.database.ChatQueries
import com.yet1other.bit.database.ChatSummaries
import com.yet1other.bit.database.block.PeerBlocked
import com.yet1other.bit.database.block.isBlocked
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Peers and their private chats. */
/** Keys proven by a Noise handshake (ADR-029). */
class ProvenPeer(val peerId: ByteArray, val fingerprint: ByteArray, val noiseKey: ByteArray, val signingKey: ByteArray)

interface ChatDao {
    /**
     * Records the peer as seen and makes sure its private chat exists (one transaction). Returns the chat id. Throws
     * [com.yet1other.bit.database.block.PeerBlocked] when there is no chat and the peer is blocked: none is made for it (ADR-060).
     */
    suspend fun ensurePrivateChat(peerId: ByteArray, nowMs: Long): Long

    /**
     * A peer whose keys a handshake proved (ADR-029): the peer row with its keys and its private chat, in one transaction.
     * Of a blocked peer only the row: no chat is made or brought up (ADR-060), and null when there is none.
     */
    suspend fun recordPeer(peer: ProvenPeer, nowMs: Long): Long?

    /**
     * The private chat with [peerId], made with its peer row when there is none (one transaction), because the user asked for
     * it. The peer is not marked as seen, and [chatSummaries] leaves a new chat out until it has a message or
     * [recordPeer] its peer.
     */
    suspend fun openPrivateChat(peerId: ByteArray, nowMs: Long): Long

    /** The user opened a private chat: it is never swept. Writes only the first time, and nothing for a chat of another kind. */
    suspend fun markOpened(chatId: Long)

    fun chatSummaries(): Flow<List<ChatSummaries>>

    fun chat(chatId: Long): Flow<ChatById?>

    suspend fun peerOf(chatId: Long): ByteArray?

    /**
     * Peer ids of the private chats the user ever sent a message in. Set with the message itself
     * (`MessageDao.insertOutgoing`) and kept when messages are deleted; gone only with the chat row.
     */
    suspend fun peersUserWroteTo(): List<ByteArray>

    /** Pins or unpins private chats. An archived chat is never pinned: pinning one does nothing. */
    suspend fun setPinned(chatIds: Collection<Long>, on: Boolean)

    /**
     * Archives (and unpins) or unarchives private chats. An archived chat comes back by itself with a new message
     * from its peer unless muted, and with a message you send (`MessageDao.insertIncoming`, `insertOutgoing`).
     */
    suspend fun setArchived(chatIds: Collection<Long>, on: Boolean)

    /** Mutes or unmutes private chats. A muted chat stays archived when its peer writes. */
    suspend fun setMuted(chatIds: Collection<Long>, on: Boolean)
}

@Inject
internal class DefaultChatDao(
    private val database: AppDatabase,
    private val dispatchers: AppDispatchers,
) : ChatDao {

    override suspend fun ensurePrivateChat(peerId: ByteArray, nowMs: Long): Long = withContext(dispatchers.io) {
        database.transactionWithResult {
            if (database.isBlocked(peerId)) return@transactionWithResult database.chatQueries.chatIdForPeer(peerId).awaitAsOneOrNull() ?: throw PeerBlocked()
            database.chatQueries.insertPeer(peerId, nowMs, nowMs)
            database.chatQueries.touchPeer(nowMs, peerId)
            database.chatQueries.insertPrivateChat(peerId, nowMs)
            database.chatQueries.chatIdForPeer(peerId).awaitAsOne()
        }
    }

    override suspend fun recordPeer(peer: ProvenPeer, nowMs: Long): Long? = withContext(dispatchers.io) {
        database.transactionWithResult {
            database.chatQueries.insertPeer(peer.peerId, nowMs, nowMs)
            database.chatQueries.touchPeer(nowMs, peer.peerId)
            database.chatQueries.setPeerKeys(peer.fingerprint, peer.noiseKey, peer.signingKey, peer.peerId)
            database.verifiedQueries.endVerifiedOfOtherKeys(peer_id = peer.peerId, fingerprint = peer.fingerprint)
            if (!database.isBlocked(peer.peerId)) {
                database.chatQueries.insertPrivateChat(peer.peerId, nowMs)
                database.chatQueries.showOpenedChat(now = nowMs, peer_id = peer.peerId)
            }
            database.chatQueries.chatIdForPeer(peer.peerId).awaitAsOneOrNull()
        }
    }

    override suspend fun openPrivateChat(peerId: ByteArray, nowMs: Long): Long = withContext(dispatchers.io) {
        database.transactionWithResult {
            database.chatQueries.insertPeerFromLive(peer_id = peerId, now = nowMs)
            database.chatQueries.insertOpenedChat(peerId)
            database.chatQueries.chatIdForPeer(peerId).awaitAsOne().also { database.chatQueries.touch(it) }
        }
    }

    override suspend fun markOpened(chatId: Long) = withContext(dispatchers.io) {
        database.transaction { database.chatQueries.touch(chatId) }
    }

    override fun chatSummaries(): Flow<List<ChatSummaries>> =
        database.chatQueries.chatSummaries().asFlow().mapToList(dispatchers.io)

    override fun chat(chatId: Long): Flow<ChatById?> =
        database.chatQueries.chatById(chatId).asFlow().mapToOneOrNull(dispatchers.io)

    override suspend fun peerOf(chatId: Long): ByteArray? = withContext(dispatchers.io) {
        database.chatQueries.chatById(chatId).awaitAsOneOrNull()?.peer_id
    }

    override suspend fun peersUserWroteTo(): List<ByteArray> = withContext(dispatchers.io) {
        database.chatQueries.peersUserWroteTo().awaitAsList()
    }

    override suspend fun setPinned(chatIds: Collection<Long>, on: Boolean) {
        if (chatIds.isEmpty()) return
        withContext(dispatchers.io) { database.chatQueries.setPinned(on.toFlag(), chatIds) }
    }

    override suspend fun setArchived(chatIds: Collection<Long>, on: Boolean) {
        if (chatIds.isEmpty()) return
        withContext(dispatchers.io) { database.chatQueries.setArchived(on.toFlag(), chatIds) }
    }

    override suspend fun setMuted(chatIds: Collection<Long>, on: Boolean) {
        if (chatIds.isEmpty()) return
        withContext(dispatchers.io) { database.chatQueries.setMuted(on.toFlag(), chatIds) }
    }
}

private fun Boolean.toFlag(): Long = if (this) 1L else 0L

/** Inside a transaction. Asks first: every list is read again after an UPDATE, also one that changes nothing. */
internal suspend fun ChatQueries.touch(chatId: Long) {
    if (isUntouched(chatId).awaitAsOne() > 0) setTouched(chatId)
}
