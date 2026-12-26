package com.yet1other.bit.database

import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 17 -> 18 (blocked peers), with foreign keys on, as the app's drivers do. */
class BlockMigrationTest {

    private val before = 17L
    private val file: File = Files.createTempFile("schema", ".db").toFile()
    private val schema = AppDatabase.Schema.synchronous()
    private val url get() = "jdbc:sqlite:${file.path}"
    private var migrated: JdbcSqliteDriver? = null

    @AfterTest
    fun tearDown() {
        migrated?.close()
        file.delete()
    }

    /** The one column of [sql]. */
    private fun SqlDriver.rows(sql: String): List<String?> = executeQuery(
        null,
        sql,
        { cursor ->
            val rows = mutableListOf<String?>()
            while (cursor.next().value) rows += cursor.getString(0)
            QueryResult.Value(rows.toList())
        },
        0,
    ).value

    private val peer = "X'0101010101010101'"

    private val rowsOfSeventeen = listOf(
        "INSERT INTO peer(peer_id, nickname, first_seen, last_seen) VALUES ($peer, 'Alex', 1, 2)",
        "INSERT INTO chat(chat_id, kind, peer_id, last_activity, touched) VALUES (1, 'PRIVATE', $peer, 30, 1), (2, 'LIVE', NULL, 50, 0)",
        "INSERT INTO private_message(message_id, chat_id, sender, sender_seq, sent_at, sort_key, body, status, unread) VALUES " +
            "(X'B1', 1, $peer, 1, 30, 30, 'theirs', 'RECEIVED', 1), (X'B2', 1, NULL, 1, 31, 31, 'mine', 'QUEUED', 0)",
        "INSERT INTO live_message(message_id, chat_id, sender, sent_at, received_at, sort_key, kind, body, status) VALUES " +
            "(X'C1', 2, zeroblob(16), 40, 40, 40, 'TEXT', 'in public', 'RECEIVED')",
        "INSERT INTO outbox(message_id, recipient, kind, state, attempts, expires_at) VALUES (X'B2', $peer, 'PRIVATE_TEXT', 'PENDING', 0, 100)",
        "INSERT INTO file_message(message_id, name, size, sha256, file_key, chunk_size, offer, expires_at, state) VALUES " +
            "(X'B1', 'a.pdf', 3, zeroblob(32), zeroblob(32), 1024, 1, 9, 'OFFERED')",
    )

    /** The committed schema 1 file at [version] with [statements]; [read] sees it before it is migrated by a driver of its own. */
    private fun migrate(version: Long, statements: List<String>, read: (SqlDriver) -> Unit = {}): JdbcSqliteDriver {
        File("src/commonMain/sqldelight/databases/1.db").copyTo(file, overwrite = true)
        JdbcSqliteDriver(url, Properties()).use { old ->
            schema.migrate(old, 1, version)
            statements.forEach { old.execute(null, it, 0) }
            read(old)
        }
        migrated?.close()
        return JdbcSqliteDriver(url, foreignKeysOn()).also {
            migrated = it
            schema.migrate(it, version, schema.version)
        }
    }

    /** Every row of [tables], a table with its columns. */
    private fun SqlDriver.all(tables: Map<String, List<String>>): List<String?> = tables.flatMap { (table, columns) ->
        rows("SELECT '$table' || ${columns.joinToString(" || ") { "'|' || quote(\"$it\")" }} FROM $table ORDER BY 1")
    }

    @Test
    fun noRowIsLostAndNobodyIsBlocked() {
        var tables = emptyMap<String, List<String>>()
        var old = emptyList<String?>()
        val db = migrate(before, rowsOfSeventeen) { driver ->
            tables = driver.names("table").associateWith { table -> driver.columns(table).map { it.substringBefore(' ') } }
            old = driver.all(tables)
        }

        assertTrue(old.size >= 8, "the test has something to compare")
        assertEquals(old, db.all(tables))
        assertEquals(emptyList(), db.rows("SELECT hex(peer_id) FROM blocked_peer"))
        assertEquals(emptyList(), db.rows("PRAGMA foreign_key_check"))
    }

    private fun SqlDriver.names(type: String): List<String> =
        rows("SELECT name FROM sqlite_master WHERE type = '$type' AND name NOT LIKE 'sqlite_%' ORDER BY name").filterNotNull()

    private fun SqlDriver.columns(table: String): List<String> =
        rows("SELECT name || ' ' || type || ' ' || \"notnull\" || ' ' || coalesce(dflt_value, '') || ' ' || pk FROM pragma_table_info('$table') ORDER BY cid")
            .filterNotNull()

    @Test
    fun aRowThatNamesNoPeerIsRefused() {
        val db = migrate(before, rowsOfSeventeen)
        fun block(peer: String, fingerprint: String = "NULL") =
            db.execute(null, "INSERT INTO blocked_peer(peer_id, fingerprint, nickname, since) VALUES ($peer, $fingerprint, NULL, 1)", 0)
        for ((id, fingerprint) in listOf("zeroblob(7)" to "NULL", "NULL" to "NULL", "zeroblob(8)" to "zeroblob(32)")) {
            assertFailsWith<Exception>("$id $fingerprint") { block(id, fingerprint) }
        }
        block("zeroblob(8)", "zeroblob(16)")
        assertFailsWith<Exception>("twice") { block("zeroblob(8)") }
    }
}
