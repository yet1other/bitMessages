package com.yet1other.bit.wipe

import com.yet1other.bit.database.saved.SavedToKeep
import com.yet1other.bit.domain.saved.SavedItem
import com.yet1other.bit.vault.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What the emergency wipe erases in this app (architecture §6.6). The order is [WipeSteps]'s; every step can run
 * again after a crash. Runs on the main thread (a hold) or inside the launch's blocking resume, so file work moves to
 * a background thread and nothing here waits for the main thread.
 */
internal class AppWipeSteps(
    private val secrets: SecretStore,
    private val radio: RadioSwitch,
    private val database: DatabaseSwitch,
    private val keep: SavedKeep,
    private val platform: PlatformWipe,
    private val audio: AudioSwitch,
    private val files: FileSwitch,
    /** iOS: the process goes on after the wipe, so the old mesh ends by itself. On Android it ends with the process. */
    private val mesh: MeshSwitch? = null,
) : WipeSteps {

    /**
     * ADR-052, wipe rules 2 to 4. Whatever an earlier wipe kept goes first, and the step fails if it does not. Then
     * Saved messages are copied, if the user chose to keep them, from the database file itself: the same for a hold and
     * for a resume at launch, which has no graph. Without `app.db` this step had finished before an interruption, and
     * the copy it made is left as it is. A voice note that plays or records stops here too ([AudioSwitch]), on every
     * way into the erase.
     */
    override suspend fun stopRuntime() {
        radio.fence()
        val databaseLeft = withContext(Dispatchers.Default) { platform.databaseExists() }
        if (databaseLeft) keep.clear()
        // Before the files go: the graph that is wiped can no longer start a statement or open a connection.
        database.seal()
        mesh?.end()
        // ADR-052 amendment 1, rule 8: the note that plays and the one being recorded end here, before any file goes.
        // After the radio fence and the seal, so a recording that the stop ends can neither be sent nor stored.
        audio.stop()
        if (databaseLeft) {
            keep.copy {
                database.awaitIdle()
                platform.savedToKeep()?.map { SavedItem(it.text, it.from) }
            }
        }
        platform.stopService()
    }

    /**
     * Interim until `KeyVault.wipeAll()` (ADR-005: clearAll on the stores): the identity entry is overwritten with
     * nothing, which `DefaultKeyVault` reads as Absent. The store's only other entry is [SavedKeep.ENTRY], which step 1 has
     * already cleared, or filled for a user who keeps Saved messages (ADR-052).
     */
    override suspend fun eraseKeys() = secrets.put(IDENTITY_ENTRY, "")

    /**
     * The files of the chats before the database that knows them (ADR-049 §4). One that cannot be deleted fails the step, but the database, which
     * has the keys of the files, goes all the same: what is left cannot be read.
     */
    override suspend fun eraseDatabase() {
        try {
            files.wipe()
        } finally {
            // A statement that had passed the gate before the seal finishes on the old files first.
            database.awaitIdle()
            withContext(Dispatchers.Default) { platform.deleteDatabase() }
        }
    }

    override suspend fun eraseFiles() = withContext(Dispatchers.Default) { platform.deleteFiles() }

    override suspend fun clearSystemTraces() = platform.clearSystemTraces()

    companion object {
        /** `DefaultKeyVault`'s entry (private there); `WipeStepsTest` fails if the two drift apart. */
        internal const val IDENTITY_ENTRY = "identity.keys.v2"
    }
}

/** The platform's part of the wipe. Each throws when it could not finish; erasing what is gone succeeds. */
internal interface PlatformWipe {
    /** Android: the mesh foreground service. Apple: nothing. */
    fun stopService()

    /** `app.db` is there: a wipe has not reached the database step yet. */
    fun databaseExists(): Boolean

    /**
     * The Saved messages to keep, read from `app.db` over a short-lived connection of its own; null when the user did not
     * choose to keep them. Blocking; throws when the file cannot be read, and the wipe then keeps nothing.
     */
    fun savedToKeep(): List<SavedToKeep>?

    /** `app.db`, then its side files ([databaseExists] decides what a resumed wipe repeats). */
    fun deleteDatabase()

    /** Media, partial transfers, avatars and caches. */
    fun deleteFiles()

    /** Notifications; Android: dynamic shortcuts. */
    suspend fun clearSystemTraces()
}
