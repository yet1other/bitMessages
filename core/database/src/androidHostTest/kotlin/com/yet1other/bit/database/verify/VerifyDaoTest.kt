package com.yet1other.bit.database.verify

import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.yet1other.bit.common.AppDispatchers
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.chat.ProvenPeer
import com.yet1other.bit.database.di.DatabaseDaos
import com.yet1other.bit.database.foreignKeysOn
import com.yet1other.bit.database.peer.AnnouncedPeer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VerifyDaoTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, foreignKeysOn()).also { AppDatabase.Schema.synchronous().create(it) }
    private val daos = DatabaseDaos.create(AppDatabase(driver), AppDispatchers(io = Dispatchers.Unconfined))
    private val verified = daos.verified

    private fun fingerprint(n: Int) = ByteArray(32) { n.toByte() }
    private fun id(n: Int) = fingerprint(n).copyOf(8)

    private suspend fun met(n: Int) = daos.chats.recordPeer(ProvenPeer(id(n), fingerprint(n), ByteArray(32) { 7 }, ByteArray(32) { 8 }), nowMs = 1)

    private suspend fun DatabaseDaos.isVerified(n: Int) = peers.peer(id(n)).first()?.verified

    @Test
    fun theNewestIsFirstAndEveryViewOfThePeerSaysSo() = runTest {
        val chat = checkNotNull(met(1))
        met(2)
        assertTrue(verified.verify(id(1), fingerprint(1), atMs = 10))
        assertTrue(verified.verify(id(2), fingerprint(2), atMs = 11))
        assertEquals(listOf(2 to 11L, 1 to 10L), verified.verified().first().map { it.peer_id[0].toInt() to it.verified_at })
        assertTrue(verified.verify(id(1), fingerprint(1), atMs = 12), "again")
        assertEquals(listOf(1, 2), verified.verified().first().map { it.peer_id[0].toInt() })

        verified.unverify(id(2))
        assertEquals(listOf(1), verified.ids().map { it[0].toInt() })
        assertEquals(mapOf(1 to true, 2 to false), daos.peers.people().first().associate { it.peer_id[0].toInt() to it.verified })
        assertEquals(mapOf(1 to true, 2 to false), daos.chats.chatSummaries().first().associate { it.peer_id!![0].toInt() to it.verified })
        assertEquals(true, daos.chats.chat(chat).first()?.verified)
        assertEquals(true, daos.isVerified(1))
    }

    /** A peer id is 8 bytes: another key with the same one is another person. */
    @Test
    fun otherKeysThanThoseOfTheRowAreNotVerified() = runTest {
        met(1)
        assertFalse(verified.verify(id(1), id(1) + ByteArray(24), atMs = 10))
        assertEquals(false, daos.isVerified(1))
    }

    /** The user never checked those, whatever they checked before; and the first keys that come back are not verified by themselves either. */
    @Test
    fun aSessionWithOtherKeysUnderTheSameIdEndsIt() = runTest {
        val chat = met(1)
        daos.peers.setAnnounced(AnnouncedPeer(fingerprint(1), "Alex", null, sequence = 1))
        assertTrue(verified.verify(id(1), fingerprint(1), atMs = 10))
        met(1)
        assertEquals(true, daos.isVerified(1), "the same keys in a new session")

        val other = ProvenPeer(id(1), id(1) + ByteArray(24), ByteArray(32) { 17 }, ByteArray(32) { 18 })
        assertEquals(chat, daos.chats.recordPeer(other, nowMs = 2))
        assertEquals(false, daos.isVerified(1))
        assertEquals(emptyList(), verified.ids())
        assertFalse(verified.verify(id(1), other.fingerprint, atMs = 11), "the row keeps its first keys")
        met(1)
        assertEquals(false, daos.isVerified(1))
    }

    @Test
    fun withoutASessionThereIsNothingToVerify() = runTest {
        assertFalse(verified.verify(id(1), fingerprint(1), atMs = 10), "no row")
        daos.chats.openPrivateChat(id(1), nowMs = 1)
        daos.peers.setAnnounced(AnnouncedPeer(fingerprint(1), "Alex", null, sequence = 1))
        assertFalse(verified.verify(id(1), fingerprint(1), atMs = 10), "only an announce")
        assertNull(verified.keys(id(1)).first())
        assertEquals(emptyList(), verified.verified().first())
    }

    @Test
    fun aBlockKeepsItAndLetsNobodyBecomeVerified() = runTest {
        met(1)
        met(2)
        verified.verify(id(1), fingerprint(1), atMs = 10)
        daos.blocks.block(id(1), nowMs = 11)
        daos.blocks.block(id(2), nowMs = 11)
        assertFalse(verified.verify(id(2), fingerprint(2), atMs = 12))
        assertEquals(mapOf(1 to true, 2 to false), daos.blocks.blocked().first().associate { it.peer_id[0].toInt() to it.verified })
        assertEquals(listOf(true), verified.verified().first().map { it.blocked })
    }

    /** Sessions and announces come for years after it. */
    @Test
    fun itOutlivesWhatThePeerDoes() = runTest {
        met(1)
        verified.verify(id(1), fingerprint(1), atMs = 10)
        met(1)
        daos.peers.setSeen(AnnouncedPeer(fingerprint(1), "Alex", null, sequence = 1), seenAtMs = 20)
        assertEquals(true, daos.isVerified(1))
        val keys = checkNotNull(verified.keys(id(1)).first())
        assertContentEquals(ByteArray(32) { 7 }, keys.noise_key)
        assertContentEquals(ByteArray(32) { 8 }, keys.signing_key)
    }
}
