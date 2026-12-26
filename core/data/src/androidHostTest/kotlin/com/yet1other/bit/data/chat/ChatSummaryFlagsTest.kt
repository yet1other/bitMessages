package com.yet1other.bit.data.chat

import com.yet1other.bit.database.ChatById
import com.yet1other.bit.database.ChatSummaries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatSummaryFlagsTest {

    private fun row(pinned: Long, archived: Long, muted: Long, unread: Long = 0) = ChatSummaries(
        chat_id = 1, peer_id = null, last_activity = 10, pinned = pinned, archived = archived, muted = muted, unread = unread,
        last_id = null, last_body = null, last_mine = false, last_status = null, last_at = null,
        last_media_mime = null, last_media_codec = null, last_voice_ms = null, last_photo = false, last_file = null,
        user_wrote = 0, nickname = null, avatar_seed = null, last_seen = null, verified = false, blocked = false,
    )

    @Test
    fun aVoiceNoteReachesTheHomeRowWithItsLength() {
        val voice = row(0, 0, 0).copy(last_id = ByteArray(16), last_body = "", last_mine = false, last_at = 5,
            last_media_mime = "audio/opus", last_media_codec = 2, last_voice_ms = 12_400,
        ).toDomain(emptySet())
        assertEquals("" to 12_400.milliseconds, voice.lastMessage?.let { it.text to it.voice })
        assertEquals(null, row(0, 0, 0).copy(last_id = ByteArray(16), last_body = "hi", last_at = 5).toDomain(emptySet()).lastMessage?.voice)
    }

    @Test
    fun aFileReachesTheHomeRowWithItsNameAndCaption() {
        val last = row(0, 0, 0).copy(last_id = ByteArray(16), last_body = "read this", last_at = 5, last_file = "a.pdf").toDomain(emptySet()).lastMessage
        assertEquals(Triple("read this", "a.pdf", false), last?.let { Triple(it.text, it.file, it.needsUpdate) })
    }

    @Test
    fun aPhotoReachesTheHomeRowWithItsCaptionAndAnUnknownPictureAsksForAnUpdate() {
        val photo = row(0, 0, 0).copy(last_id = ByteArray(16), last_body = "the sea", last_at = 5, last_media_mime = "image/jpeg", last_photo = true)
        fun last(row: ChatSummaries) = row.toDomain(emptySet()).lastMessage?.let { Triple(it.text, it.photo, it.needsUpdate) }
        assertEquals(Triple("the sea", true, false), last(photo))
        assertEquals(Triple("", false, true), last(photo.copy(last_body = "", last_photo = false)))
    }

    @Test
    fun theThreeFlagsReachTheHomeRow() {
        val plain = row(0, 0, 0).toDomain(emptySet())
        assertEquals(listOf(false, false, false), listOf(plain.pinned, plain.archived, plain.muted))

        val pinned = row(1, 0, 1).toDomain(emptySet())
        assertEquals(listOf(true, false, true), listOf(pinned.pinned, pinned.archived, pinned.muted))

        val archived = row(0, 1, 0).toDomain(emptySet())
        assertEquals(listOf(false, true, false), listOf(archived.pinned, archived.archived, archived.muted))
    }

    @Test
    fun theUnreadCountReachesTheHomeRow() {
        assertEquals(0, row(0, 0, 0).toDomain(emptySet()).unread)
        assertEquals(3, row(0, 1, 1, unread = 3).toDomain(emptySet()).unread)
    }

    @Test
    fun theMutedFlagReachesTheChatHeader() {
        fun row(muted: Long) = ChatById(chat_id = 1, peer_id = null, muted = muted, user_wrote = 0, nickname = null, avatar_seed = null, last_seen = null, verified = false, blocked = false)
        assertFalse(row(muted = 0).toDomain(emptySet()).muted)
        assertTrue(row(muted = 1).toDomain(emptySet()).muted)
    }
}
