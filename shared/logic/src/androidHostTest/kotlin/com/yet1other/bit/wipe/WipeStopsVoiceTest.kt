package com.yet1other.bit.wipe

import com.yet1other.bit.common.state.MonotonicClock
import com.yet1other.bit.common.state.SystemClocks
import com.yet1other.bit.database.saved.SavedToKeep
import com.yet1other.bit.di.MemoryFileDisk
import com.yet1other.bit.domain.audio.AudioShutdown
import com.yet1other.bit.domain.wipe.WipeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * ADR-052 amendment 1, rule 8: the wipe stops a voice note that plays or is being recorded, in a private chat or in
 * Saved messages alike, at the start of the erase and before any file goes. [FakeVoice] stands for the graph's player
 * and recorder (core:audio's AudioGate, whose own test checks that a stopped part is dropped and nothing starts again);
 * a recording has its part in the drafts folder.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WipeStopsVoiceTest {

    private val dir: File = Files.createTempDirectory("wipe-voice").toFile()
    private val drafts = File(dir, "VoiceDrafts").apply { mkdirs() }
    private val marker = MemoryMarker()
    private val databases = DatabaseSwitch()
    private val log = mutableListOf<String>()
    private val audio = AudioSwitch()
    private val voice = FakeVoice()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    @Test
    fun the_hold_stops_a_note_that_plays_before_any_file_goes_and_leaves_no_voice_file() = runBlocking {
        voice.play()
        audio.attach(voice)
        val wipe = DefaultWipeService(marker, steps(), scope, SystemClocks.monotonic) { log += "after" }

        wipe.holdStarted()
        withTimeout(15_000) { wipe.state.first { it == WipeState.Idle && "after" in log } }

        assertFalse(voice.playing)
        assertStoppedFirstAndNothingLeft()
    }

    @Test
    fun the_erase_stops_a_recording_whose_part_is_dropped_and_nothing_is_written_after_it() = runTest {
        voice.record()
        audio.attach(voice)

        assertTrue(wipe().resumeIfMarked())

        assertFalse(voice.recording, "the microphone is off")
        assertStoppedFirstAndNothingLeft()
    }

    @Test
    fun a_released_hold_leaves_the_note_playing_and_the_recording_going() = runTest {
        voice.play()
        voice.record()
        audio.attach(voice)
        val wipe = DefaultWipeService(marker, steps(), backgroundScope, MonotonicClock { testScheduler.currentTime }) {}

        wipe.holdStarted()
        advanceTimeBy(2_000)
        wipe.holdReleased()
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(WipeState.Idle, wipe.state.value)
        assertTrue(voice.playing)
        assertTrue(voice.recording)
        assertEquals(emptyList(), log)
    }

    @Test
    fun a_stop_that_throws_does_not_hold_the_wipe_up() = runTest {
        voice.record()
        voice.failStop = true
        audio.attach(voice)

        assertTrue(wipe().resumeIfMarked())

        assertFalse(marker.exists(), "the wipe finished")
        assertEquals(listOf("databaseExists", "shutDown", "stopService", "deleteDatabase", "deleteFiles"), log)
        assertEquals(emptyList(), drafts.listFiles().orEmpty().toList())
    }

    @Test
    fun a_wipe_with_no_graph_and_nothing_playing_stops_nothing() = runTest {
        assertTrue(wipe().resumeIfMarked())

        assertEquals(listOf("databaseExists", "stopService", "deleteDatabase", "deleteFiles"), log)
    }

    private fun assertStoppedFirstAndNothingLeft() {
        // After the radio fence and the database seal (both in step 1, before the database is checked again, see
        // AppWipeSteps), before the database and the files are deleted.
        assertEquals(listOf("databaseExists", "shutDown", "stopService", "deleteDatabase", "deleteFiles"), log.filter { it != "after" })
        assertEquals(emptyList(), drafts.listFiles().orEmpty().toList(), "no voice file is left")
    }

    /** A wipe that a kill interrupted after the marker; the resume runs the same steps as a hold. */
    private fun TestScope.wipe() =
        DefaultWipeService(marker.also { it.write() }, steps(), backgroundScope, MonotonicClock { testScheduler.currentTime }) {}

    private fun steps() = AppWipeSteps(
        MapSecretStore(),
        RadioSwitch({ QuietRadio }, scope),
        databases,
        SavedKeep(MapSecretStore(), scope, wipePending = marker::exists),
        object : PlatformWipe {
            override fun stopService() { log += "stopService" }
            override fun databaseExists(): Boolean {
                log += "databaseExists"
                return false
            }
            override fun savedToKeep(): List<SavedToKeep>? = null
            override fun deleteDatabase() { log += "deleteDatabase" }
            override fun deleteFiles() {
                log += "deleteFiles"
                drafts.deleteRecursively()
            }
            override suspend fun clearSystemTraces() = Unit
        },
        audio,
        FileSwitch(MemoryFileDisk()),
    )

    /** The graph's player and recorder behind the wipe's stop, as core:audio's AudioGate. */
    private inner class FakeVoice : AudioShutdown {
        var playing = false
        var recording = false
        var failStop = false
        fun play() {
            playing = true
        }

        fun record() {
            recording = true
            File(drafts, "part.wav").writeBytes(ByteArray(64))
        }

        override fun shutDown() {
            log += "shutDown"
            playing = false
            if (failStop) throw IllegalStateException("recorder")
            recording = false
        }
    }
}
