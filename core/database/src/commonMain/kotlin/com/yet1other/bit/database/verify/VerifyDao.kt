package com.yet1other.bit.database.verify

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.KeysOf
import com.yet1other.bit.database.VerifiedPeers
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Whom the user verified (ADR-013). Read by `:core:data`; the writes belong to messaging, which knows how the user did it. */
interface VerifyDao {
    /**
     * The user checked in person that [fingerprint], the whole one, is that of [peerId]; again: the time is the new one. False, and nothing changed:
     * no session proved these keys here, or the peer is blocked.
     */
    suspend fun verify(peerId: ByteArray, fingerprint: ByteArray, atMs: Long): Boolean

    suspend fun unverify(peerId: ByteArray)

    /** The newest first. Emits again after every write to a peer or a chat. */
    fun verified(): Flow<List<VerifiedPeers>>

    suspend fun ids(): List<ByteArray>

    /** The keys a session proved; null before the first one. Emits as [verified] does. */
    fun keys(peerId: ByteArray): Flow<KeysOf?>
}

@Inject
internal class DefaultVerifyDao(
    private val database: AppDatabase,
    private val dispatchers: AppDispatchers,
) : VerifyDao {
    private val rows get() = database.verifiedQueries

    override suspend fun verify(peerId: ByteArray, fingerprint: ByteArray, atMs: Long): Boolean = withContext(dispatchers.io) {
        rows.setVerified(at = atMs, peer_id = peerId, fingerprint = fingerprint) > 0
    }

    override suspend fun unverify(peerId: ByteArray) = withContext(dispatchers.io) {
        rows.clearVerified(peerId)
        Unit
    }

    override fun verified(): Flow<List<VerifiedPeers>> = rows.verifiedPeers().asFlow().mapToList(dispatchers.io)

    override suspend fun ids(): List<ByteArray> = withContext(dispatchers.io) { rows.verifiedIds().awaitAsList() }

    override fun keys(peerId: ByteArray): Flow<KeysOf?> = rows.keysOf(peerId).asFlow().mapToOneOrNull(dispatchers.io)
}
