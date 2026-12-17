package com.yet1other.bit.wipe

import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.yet1other.bit.AppStart
import com.yet1other.bit.database.AppDatabase
import com.yet1other.bit.database.driver.DatabaseDriverFactory
import com.yet1other.bit.database.driver.DatabaseVersionCheck
import com.yet1other.bit.database.driver.DriverResult
import com.yet1other.bit.database.saved.SavedToKeep
import com.yet1other.bit.database.saved.savedToKeep
import com.yet1other.bit.di.AppGraph
import com.yet1other.bit.domain.chat.ChatRepository
import com.yet1other.bit.domain.device.BluetoothAccess
import com.yet1other.bit.domain.device.BluetoothPermission
import com.yet1other.bit.domain.identity.IdentityState
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.domain.saved.SavedMessagesRepository
import com.yet1other.bit.domain.settings.AppVersion
import com.yet1other.bit.domain.settings.ThemeMode
import com.yet1other.bit.domain.wipe.WipeService
import com.yet1other.bit.domain.wipe.WipeState
import com.yet1other.bit.domain.wipe.WipeStep
import com.yet1other.bit.launchApp
import com.yet1other.bit.transport.radio.BleRadio
import com.yet1other.bit.transport.radio.RadioDeviceRef
import com.yet1other.bit.transport.radio.RadioEvent
import com.yet1other.bit.transport.radio.WriteResult
import com.yet1other.bit.vault.DefaultKeyVault
import com.yet1other.bit.vault.KeyVaultResult
import com.yet1other.bit.vault.SecretStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The emergency wipe end to end on the host: a real graph over a database file and a secret store, an identity and a
 * changed setting, then the app's wipe steps, then a new graph over the same file path and store, as iOS builds after
 * a wipe and Android after its restart. Nothing of the first identity may be left, and the first graph, still in
 * memory as on iOS, cannot reach the new database file (review of PR 13, finding 1).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WipeStepsTest {

    private val dir: File = Files.createTempDirectory("wipe-app").toFile()
    private val database = File(dir, "app.db")
    private val secrets = MapSecretStore()
    private val databases = DatabaseSwitch()
    private val marker = MemoryMarker()

    /** Trouble while a wipe reads the old database, and while it deletes: what a test makes of them. */
    private var onRead: () -> Unit = {}
    private var onDelete: () -> Unit = {}
    private var onFiles: () -> Unit = {}
    private val keep = keep(secrets)

    @AfterTest
    fun tearDown() {
        // A graph's repository scopes outlive the test: a settings write notifies their flows, which query again
        // on Dispatchers.Default. Cut them off as a wipe does before the files go, or a late query fails to open
        // the deleted file and the next test fails on that leaked exception.
        databases.seal()
        runBlocking { databases.awaitIdle() }
        dir.deleteRecursively()
    }

    @Test
    fun after_the_wipe_the_database_the_settings_and_the_identity_entry_are_gone() = runTest {
        val before = graph()
        before.identityRepository.state.first { it != IdentityState.Loading }
        before.identityRepository.prepare()
        assertEquals(true, before.identityRepository.finish("Ruslan"))
        before.identityRepository.state.filter { it is IdentityState.Ready }.first()
        before.settingsRepository.setTheme(ThemeMode.Dark)
        assertIs<KeyVaultResult.Present<*>>(DefaultKeyVault(secrets).identity())

        // A wipe that a kill interrupted after the marker: the launch resume runs every step (a hold runs the same).
        val wipe = wipe(keep)
        assertEquals(true, wipe.resumeIfMarked())
        assertEquals(WipeState.Idle, wipe.state.value)

        listOf("", "-wal", "-shm", "-journal").forEach { assertFalse(File(database.path + it).exists(), "app.db$it") }
        // The vault's own reader sees no identity: the entry name here and in DefaultKeyVault still match.
        assertEquals(KeyVaultResult.Absent, DefaultKeyVault(secrets).identity())

        databases.next()
        val after = graph()
        assertEquals(IdentityState.NeedsOnboarding, after.identityRepository.state.first { it != IdentityState.Loading })
        assertEquals(ThemeMode.System, after.settingsRepository.theme.first())

        // The old graph writes again, as its runtime or a repository scope could after the reset: it is cut off.
        assertFailsWith<CancellationException> { before.settingsRepository.setTheme(ThemeMode.Light) }
        assertEquals(ThemeMode.System, after.settingsRepository.theme.first())
    }

    @Test
    fun with_the_switch_off_saved_messages_come_back_after_the_wipe_and_the_switch_stays_off() = runTest {
        val before = graph()
        assertEquals(true, before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null), SavedItem("Meet at the tent", from = "3F2A"))))
        before.savedMessages.setEraseOnWipe(false)

        val wipe = wipe(keep)
        // In real time: the copy's time limit must not run on the test's virtual clock while the database answers.
        assertEquals(true, withContext(Dispatchers.Default) { wipe.resumeIfMarked() })
        listOf("", "-wal", "-shm", "-journal").forEach { assertFalse(File(database.path + it).exists(), "app.db$it") }

        databases.next()
        val after = graph()
        keep.attach(after.savedRestore)
        val restored = after.chatRepository.messages(after.savedMessages.chat()).first { it.size == 2 }
        assertEquals(listOf("Gate code 4417", "Meet at the tent"), restored.map { it.text })
        assertEquals(listOf(null, "3F2A"), restored.map { it.forwardedFrom })
        assertEquals(false, after.savedMessages.eraseOnWipe.first { !it })
        // The copy is put back once: the entry is emptied last.
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (secrets.get(SavedKeep.ENTRY) != "") delay(10) } }
    }

    @Test
    fun with_the_switch_on_nothing_of_saved_messages_is_kept() = runTest {
        val before = graph()
        assertEquals(true, before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null))))

        val wipe = wipe(keep)
        // In real time: the copy's time limit must not run on the test's virtual clock while the database answers.
        assertEquals(true, withContext(Dispatchers.Default) { wipe.resumeIfMarked() })

        assertEquals("", secrets.get(SavedKeep.ENTRY))
        databases.next()
        val after = graph()
        keep.attach(after.savedRestore)
        assertEquals(emptyList(), after.chatRepository.messages(after.savedMessages.chat()).first().map { it.text })
        assertEquals(true, after.savedMessages.eraseOnWipe.first())
    }

    @Test
    fun a_kept_copy_that_cannot_be_cleared_fails_the_wipe_and_a_retry_with_a_working_store_empties_it() = runTest {
        secrets.put(SavedKeep.ENTRY, OLD_COPY)
        val store = TroubledStore(secrets).also { it.refuse = { true } }
        val keep = keep(store)
        // Makes the file.
        graph().savedMessages.chat()
        val wipe = wipe(keep)

        assertEquals(false, withContext(Dispatchers.Default) { wipe.resumeIfMarked() })
        assertEquals(WipeState.Failed(WipeStep.StopRuntime), wipe.state.value)
        assertEquals(true, marker.exists())
        assertEquals(OLD_COPY, secrets.get(SavedKeep.ENTRY))
        assertEquals(true, database.exists(), "nothing after the failed step ran")

        store.refuse = { false }
        assertEquals(true, withContext(Dispatchers.Default) { wipe.resumeIfMarked() })
        assertEquals(WipeState.Idle, wipe.state.value)
        assertEquals("", secrets.get(SavedKeep.ENTRY))
    }

    @Test
    fun the_old_copy_is_not_put_back_while_a_wipe_is_unfinished() = runTest {
        secrets.put(SavedKeep.ENTRY, OLD_COPY)
        marker.write()
        val graph = graph()

        keep.attach(graph.savedRestore)

        withContext(Dispatchers.Default) { delay(300) }
        assertEquals(emptyList(), savedTexts(graph))
        assertEquals(OLD_COPY, secrets.get(SavedKeep.ENTRY))
    }

    @Test
    fun with_the_switch_on_an_old_copy_is_not_restored() = runTest {
        val before = graph()
        assertEquals(true, before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null))))
        secrets.put(SavedKeep.ENTRY, OLD_COPY)

        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep).resumeIfMarked() })

        assertNothingRestored()
    }

    @Test
    fun killed_after_the_marker_the_resumed_wipe_keeps_the_notes_with_the_switch_off() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null), SavedItem("Meet at the tent", from = "3F2A")))
        before.savedMessages.setEraseOnWipe(false)

        // The next process: no graph was ever attached to the wipe.
        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep(secrets)).resumeIfMarked() })

        assertRestored("Gate code 4417", "Meet at the tent")
    }

    @Test
    fun killed_after_the_marker_the_resumed_wipe_erases_the_notes_with_the_switch_on() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null)))

        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep(secrets)).resumeIfMarked() })

        assertNothingRestored()
    }

    @Test
    fun killed_after_the_database_was_deleted_the_resumed_wipe_leaves_the_copy() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null)))
        before.savedMessages.setEraseOnWipe(false)
        onFiles = { error("killed") }
        assertEquals(false, withContext(Dispatchers.Default) { wipe(keep(secrets)).resumeIfMarked() })
        assertFalse(database.exists())

        onFiles = {}
        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep(secrets)).resumeIfMarked() })

        assertRestored("Gate code 4417")
    }

    @Test
    fun a_resumed_wipe_that_fails_opens_only_C11_and_its_retry_leads_to_a_start_with_the_kept_notes() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null)))
        before.savedMessages.setEraseOnWipe(false)
        marker.write()
        onFiles = { error("a folder that cannot be emptied") }
        val finished = CompletableDeferred<Unit>()
        val service = DefaultWipeService(marker, steps(), backgroundScope) { finished.complete(Unit) }
        // As the apps: the graph and its copy of Saved messages hang off the launch.
        val start = launch(service)

        assertEquals(WipeState.Failed(WipeStep.Files), service.state.value)
        assertIs<AppStart.WipeUnfinished>(start)
        assertFalse(database.exists(), "no graph made a new database")

        onFiles = {}
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            start.wipe(DefaultComponentContext(LifecycleRegistry())) {}.onHoldStarted()
            finished.await()
        } finally {
            Dispatchers.resetMain()
        }
        assertFalse(marker.exists())

        // The restarted process: a switch and a service of its own.
        databases.next()
        assertIs<AppStart.Ready>(launch(DefaultWipeService(marker, steps(), backgroundScope) {}))
        assertRestored("Gate code 4417")
    }

    @Test
    fun only_the_launch_that_finished_the_wipe_refuses_the_state_the_system_saved_before_it() = runTest {
        marker.write()

        val resumed = launch(DefaultWipeService(marker, steps(), backgroundScope) {})
        assertFalse(marker.exists())
        assertFalse(assertIs<AppStart.Ready>(resumed).launch.restoresState)

        databases.next()
        val normal = launch(DefaultWipeService(marker, steps(), backgroundScope) {})
        assertTrue(assertIs<AppStart.Ready>(normal).launch.restoresState)
    }

    private fun launch(service: DefaultWipeService): AppStart = launchApp(
        service,
        RadioSwitch({ QuietRadio }, CoroutineScope(SupervisorJob() + Dispatchers.Default)),
        databases,
        check = { DatabaseVersionCheck.CanOpen },
        createGraph = { graph().also { it.savedRestore } },
    )

    @Test
    fun killed_between_the_database_and_its_side_files_the_resumed_wipe_removes_them_and_leaves_the_copy() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null)))
        before.savedMessages.setEraseOnWipe(false)
        onDelete = {
            File(database.path + "-wal").writeText("left behind")
            error("killed")
        }
        assertEquals(false, withContext(Dispatchers.Default) { wipe(keep(secrets)).resumeIfMarked() })

        onDelete = {}
        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep(secrets)).resumeIfMarked() })

        assertFalse(File(database.path + "-wal").exists())
        assertRestored("Gate code 4417")
    }

    @Test
    fun a_database_that_cannot_be_read_does_not_stop_the_wipe() = runTest {
        database.writeText("not a database, ".repeat(64))
        secrets.put(SavedKeep.ENTRY, OLD_COPY)

        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep).resumeIfMarked() })

        assertFalse(database.exists())
        assertNothingRestored()
    }

    @Test
    fun a_database_that_does_not_answer_holds_the_wipe_only_for_the_copy_limit() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null)))
        before.savedMessages.setEraseOnWipe(false)
        val answer = CountDownLatch(1)
        onRead = { answer.await(SavedKeep.KEEP_MILLIS * 6, TimeUnit.MILLISECONDS) }

        val finished = withContext(Dispatchers.Default) {
            withTimeoutOrNull(SavedKeep.KEEP_MILLIS * 4) { wipe(keep).resumeIfMarked() }
        }
        answer.countDown()

        assertEquals(true, finished)
        assertNothingRestored()
    }

    @Test
    fun a_choice_that_cannot_be_read_erases_and_an_old_copy_is_not_restored() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null)))
        before.savedMessages.setEraseOnWipe(false)
        secrets.put(SavedKeep.ENTRY, OLD_COPY)
        onRead = { error("disk") }

        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep).resumeIfMarked() })

        assertNothingRestored()
    }

    @Test
    fun notes_too_large_for_the_memory_do_not_stop_the_wipe() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null)))
        before.savedMessages.setEraseOnWipe(false)
        secrets.put(SavedKeep.ENTRY, OLD_COPY)
        onRead = { throw OutOfMemoryError("test") }

        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep).resumeIfMarked() })

        assertFalse(database.exists())
        assertNothingRestored()
    }

    @Test
    fun a_copy_that_fails_half_way_leaves_nothing() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null)))
        before.savedMessages.setEraseOnWipe(false)
        // The value lands and the write still reports a failure, as a commit that fails after its rename could.
        val store = TroubledStore(secrets).also { it.failAfter = { value -> value.isNotEmpty() } }
        val keep = keep(store)

        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep).resumeIfMarked() })

        assertNothingRestored()
    }

    @Test
    fun a_copy_slower_than_its_limit_is_cleared_even_when_it_lands_later() = runTest {
        val before = graph()
        before.savedMessages.save(listOf(SavedItem("Gate code 4417", from = null)))
        before.savedMessages.setEraseOnWipe(false)
        val store = TroubledStore(secrets).also { it.slow = { value -> value.isNotEmpty() } }
        val keep = keep(store)

        assertEquals(true, withContext(Dispatchers.Default) { wipe(keep).resumeIfMarked() })
        withContext(Dispatchers.Default) { store.idle() }

        assertEquals(1, store.landedCopies, "the cancelled write did land")
        assertNothingRestored()
    }

    @Test
    fun a_kept_text_that_cannot_be_stored_does_not_bring_the_others_back_at_every_launch() = runTest {
        secrets.put(SavedKeep.ENTRY, SavedKeep.encode(listOf(SavedItem("Gate code 4417", from = null), SavedItem(" ", from = null))))

        assertRestored("Gate code 4417")
    }

    @Test
    fun a_restore_that_cannot_clear_the_entry_runs_once_and_the_users_later_choice_stays() = runTest {
        secrets.put(SavedKeep.ENTRY, OLD_COPY)
        val refused = CompletableDeferred<Unit>()
        val store = TroubledStore(secrets).also { it.refuse = { refused.complete(Unit) } }
        val graph = graph()
        keep(store).attach(graph.savedRestore)
        refused.await()
        assertEquals(listOf("Old note"), savedTexts(graph))
        assertEquals(false, graph.savedMessages.eraseOnWipe.first())
        assertEquals(OLD_COPY, secrets.get(SavedKeep.ENTRY))

        graph.savedMessages.setEraseOnWipe(true)
        // The next launch, over the same database and with a store that works again.
        keep(secrets).attach(graph().savedRestore)
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (secrets.get(SavedKeep.ENTRY) != "") delay(10) } }

        assertEquals(listOf("Old note"), savedTexts(graph))
        assertEquals(true, graph.savedMessages.eraseOnWipe.first())
    }

    @Test
    fun a_choice_made_before_a_late_restore_stays() = runTest {
        secrets.put(SavedKeep.ENTRY, OLD_COPY)
        val graph = graph()
        graph.savedMessages.setEraseOnWipe(true)

        keep(secrets).attach(graph.savedRestore)
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (secrets.get(SavedKeep.ENTRY) != "") delay(10) } }

        assertEquals(listOf("Old note"), savedTexts(graph))
        assertEquals(true, graph.savedMessages.eraseOnWipe.first())
    }

    @Test
    fun the_kept_entry_round_trips_any_text() {
        val items = listOf(SavedItem("line one\nline two\ttab", from = null), SavedItem("Привет 👋", from = "-"))
        assertEquals(items, SavedKeep.decode(SavedKeep.encode(items)))
        assertEquals(emptyList(), SavedKeep.decode(SavedKeep.encode(emptyList())))
        assertEquals(null, SavedKeep.decode("something else"))
    }

    private fun keep(store: SecretStore) =
        SavedKeep(store, CoroutineScope(SupervisorJob() + Dispatchers.Default), wipePending = marker::exists)

    /** A wipe that a kill interrupted after the marker. */
    private fun TestScope.wipe(keep: SavedKeep) =
        DefaultWipeService(marker.also { it.write() }, steps(keep), backgroundScope) {}

    /** The launch after the wipe: no copy, no notes, and the switch at its default. */
    private suspend fun assertNothingRestored() {
        assertEquals("", secrets.get(SavedKeep.ENTRY))
        databases.next()
        val after = graph()
        keep(secrets).attach(after.savedRestore)
        withContext(Dispatchers.Default) { delay(300) }
        assertEquals(emptyList(), savedTexts(after))
        assertEquals(true, after.savedMessages.eraseOnWipe.first())
    }

    /** The launch after the wipe puts [texts] back and switches the setting off again. */
    private suspend fun assertRestored(vararg texts: String) {
        databases.next()
        val after = graph()
        keep(secrets).attach(after.savedRestore)
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (secrets.get(SavedKeep.ENTRY) != "") delay(10) } }
        assertEquals(texts.toList(), savedTexts(after))
        assertEquals(false, after.savedMessages.eraseOnWipe.first())
    }

    private suspend fun savedTexts(graph: WipeTestGraph) =
        graph.chatRepository.messages(graph.savedMessages.chat()).first().map { it.text }

    private fun steps(keep: SavedKeep = this.keep) = AppWipeSteps(
        secrets,
        RadioSwitch({ QuietRadio }, CoroutineScope(SupervisorJob() + Dispatchers.Default)),
        databases,
        keep,
        object : PlatformWipe {
            override fun stopService() = Unit
            override fun databaseExists() = database.exists()
            // As androidSavedToKeep, which needs an Android Context: read-only, and the app's own statements.
            override fun savedToKeep(): List<SavedToKeep>? {
                onRead()
                // sqlite-jdbc's open_mode flags: 1 is SQLITE_OPEN_READONLY, without CREATE.
                val readOnly = Properties().apply { setProperty("open_mode", "1") }
                return DriverManager.getConnection("jdbc:sqlite:${database.path}", readOnly).use { connection ->
                    savedToKeep { sql ->
                        connection.createStatement().use { statement ->
                            statement.executeQuery(sql).use { rows ->
                                buildList { while (rows.next()) add(List(rows.metaData.columnCount) { rows.getString(it + 1) }) }
                            }
                        }
                    }
                }
            }
            // The same files as deleteAndroidDatabase (core:database tests it), in the same order.
            override fun deleteDatabase() {
                database.delete()
                onDelete()
                listOf("-wal", "-shm", "-journal").forEach { File(database.path + it).delete() }
            }
            override fun deleteFiles() = onFiles()
            override fun clearSystemTraces() = Unit
        },
    )

    private fun graph(): WipeTestGraph = createGraphFactory<WipeTestGraph.Factory>().create(
        databases.current(
            DatabaseDriverFactory {
                DriverResult.Ok(JdbcSqliteDriver("jdbc:sqlite:${database.path}", Properties(), AppDatabase.Schema.synchronous()))
            },
        ),
        secrets,
    )
}

@DependencyGraph(AppScope::class)
internal interface WipeTestGraph : AppGraph {
    val chatRepository: ChatRepository
    val savedMessages: SavedMessagesRepository

    @Provides
    fun radio(): BleRadio = QuietRadio

    @Provides
    fun bluetooth(): BluetoothAccess = object : BluetoothAccess {
        override val permission = MutableStateFlow(BluetoothPermission.Denied)
        override suspend fun request() = BluetoothPermission.Denied
        override fun openSettings() = Unit
    }

    @Provides
    fun version(): AppVersion = AppVersion("test")

    @Provides
    fun wipe(): WipeService = object : WipeService {
        override val state = MutableStateFlow<WipeState>(WipeState.Idle)
        override fun holdStarted() = Unit
        override fun holdReleased() = Unit
    }

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides database: DatabaseDriverFactory, @Provides secrets: SecretStore): WipeTestGraph
    }
}

private class MapSecretStore : SecretStore {
    private val values = ConcurrentHashMap<String, String>()
    override suspend fun get(key: String) = values[key]
    override suspend fun put(key: String, value: String) {
        values[key] = value
    }
}

private val OLD_COPY = SavedKeep.encode(listOf(SavedItem("Old note", from = null)))

/**
 * [store] with trouble. Writes run one after another and a cancelled caller does not take its write back, as in
 * KSafe, whose writes go through one queue.
 */
private class TroubledStore(private val store: SecretStore) : SecretStore {
    @Volatile var refuse: (String) -> Boolean = { false }
    @Volatile var failAfter: (String) -> Boolean = { false }
    @Volatile var slow: (String) -> Boolean = { false }
    @Volatile var landedCopies = 0
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queue = Mutex()

    override suspend fun get(key: String) = store.get(key)

    override suspend fun put(key: String, value: String) {
        if (key != SavedKeep.ENTRY) return store.put(key, value)
        if (refuse(value)) throw IOException("refused")
        writer.async(start = CoroutineStart.UNDISPATCHED) {
            queue.withLock {
                if (slow(value)) delay(SavedKeep.KEEP_MILLIS + 500)
                store.put(key, value)
                if (value.isNotEmpty()) landedCopies++
                if (failAfter(value)) throw IOException("failed late")
            }
        }.await()
    }

    suspend fun idle() = queue.withLock { }
}

private class MemoryMarker : WipeMarker {
    private var present = false
    override fun exists() = present
    override fun write() {
        present = true
    }
    override fun delete() {
        present = false
    }
}

private object QuietRadio : BleRadio {
    override val events: Flow<RadioEvent> = emptyFlow()
    override fun startScan() = Unit
    override fun stopScan() = Unit
    override fun startAdvertising() = Unit
    override fun stopAdvertising() = Unit
    override fun connect(ref: RadioDeviceRef.Remote) = Unit
    override fun disconnect(ref: RadioDeviceRef) = Unit
    override suspend fun write(ref: RadioDeviceRef, segment: ByteArray) = WriteResult.Disconnected
}
