package com.yet1other.bit.messaging.inner

import kotlin.test.assertNull
import com.yet1other.bit.common.bytes.Decoded
import com.yet1other.bit.common.bytes.toHex
import com.yet1other.bit.domain.chat.ReactionEmoji
import com.yet1other.bit.mesh.wire.Tlv
import com.yet1other.bit.messaging.MessageId
import com.yet1other.bit.protocol.PeerCapabilities
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class InnerPayloadTest {

    private val id = MessageId(0x0102030405060708, 0x090A0B0C0D0E0F10)

    @Test
    fun privateMessageMatchesTheGoldenBytes() {
        val message = InnerPayload.PrivateMessage(id, senderSeq = 3, sentAtMs = 0x0102, text = "hi")
        val bytes = InnerPayload.encode(message)

        assertEquals(
            "01" + "8110" + "0102030405060708090a0b0c0d0e0f10" + "820400000003" + "83080000000000000102" + "84026869",
            bytes.toHex(),
        )
        assertEquals(message, (InnerPayload.decode(bytes) as Decoded.Ok).value)
    }

    @Test
    fun deliveryAckCarriesUpTo32Ids() {
        val ids = (1..32).map { MessageId(it.toLong(), -it.toLong()) }
        val bytes = InnerPayload.encode(InnerPayload.DeliveryAck(ids))

        assertEquals(1 + 1 + 2 + 32 * 16, bytes.size)
        assertEquals(InnerPayload.DeliveryAck(ids), (InnerPayload.decode(bytes) as Decoded.Ok).value)
        assertFailsWith<IllegalArgumentException> { InnerPayload.DeliveryAck(ids + id) }
    }

    @Test
    fun a4096ByteTextFitsAndOneByteMoreIsRejected() {
        val text = "é".repeat(2_048) // 4 096 bytes
        val bytes = InnerPayload.encode(InnerPayload.PrivateMessage(id, 1, 1, text))

        val decoded = (InnerPayload.decode(bytes) as Decoded.Ok).value as InnerPayload.PrivateMessage
        assertEquals(text, decoded.text)
        assertFailsWith<IllegalArgumentException> { InnerPayload.encode(InnerPayload.PrivateMessage(id, 1, 1, text + "a")) }
    }

    @Test
    fun missingFieldsAndUnknownCodesAreMalformed() {
        val ok = InnerPayload.encode(InnerPayload.PrivateMessage(id, 1, 1, "x"))

        assertIs<Decoded.Malformed>(InnerPayload.decode(ok.copyOf(20)), "cut")
        assertIs<Decoded.Malformed>(InnerPayload.decode(byteArrayOf(0x7F)), "unknown code")
        assertIs<Decoded.Malformed>(InnerPayload.decode(byteArrayOf(0x02, 0x81.toByte(), 0x03, 1, 2, 3)), "ids not 16·n")
        assertIs<Decoded.Malformed>(InnerPayload.decode(byteArrayOf(0x01, 0x84.toByte(), 0x01, 0x41)), "no id")
        assertIs<Decoded.Malformed>(InnerPayload.decode(ByteArray(0)))
    }

    @Test
    fun theVerifyPayloadsMatchTheGoldenBytesAndTakeNothingElse() {
        val value = InnerPayload.OneTimeValue(id.toBytes())
        val v = "8110" + "0102030405060708090a0b0c0d0e0f10"
        val golden = mapOf(
            InnerPayload.VerifyRequest(value) to "10$v",
            InnerPayload.VerifyConfirm(value) to "11$v",
            InnerPayload.VerifyReject(value, different = true) to "12${v}820101",
            InnerPayload.VerifyReject(value, different = false) to "12${v}820102",
        )
        for ((payload, hex) in golden) {
            val bytes = InnerPayload.encode(payload)
            assertEquals(hex, bytes.toHex())
            assertEquals(payload, (InnerPayload.decode(bytes) as Decoded.Ok).value)
            for (size in 1 until bytes.size) assertIs<Decoded.Malformed>(InnerPayload.decode(bytes.copyOf(size)), "$hex cut to $size")
            assertIs<Decoded.Malformed>(InnerPayload.decode(bytes + 0))
            assertFalse("0102" in payload.toString() || "[1, 2" in payload.toString(), "the value is in no log")
        }
        val rejected = InnerPayload.encode(InnerPayload.VerifyReject(value, different = true))
        rejected[rejected.lastIndex] = 9
        assertEquals(InnerPayload.VerifyReject(value, different = false), (InnerPayload.decode(rejected) as Decoded.Ok).value, "a reason of a later build")
        assertIs<Decoded.Malformed>(InnerPayload.decode(byteArrayOf(0x10, 0x81.toByte(), 15) + ByteArray(15)))
        assertIs<Decoded.Malformed>(InnerPayload.decode(byteArrayOf(0x10, 0x81.toByte(), 17) + ByteArray(17)))
    }

    @Test
    fun reactionsMatchTheGoldenBytes() {
        val event = MessageId(0x1111111111111111, 0x2222222222222222)
        val reactions = InnerPayload.Reactions(event, target = id, version = 0x0102, emoji = listOf("👍", "🔥"))
        val bytes = InnerPayload.encode(reactions)

        assertEquals(
            "04" + "8110" + "11111111111111112222222222222222" + "8210" + "0102030405060708090a0b0c0d0e0f10" +
                "83080000000000000102" + "840b" + "02" + "04f09f918d" + "04f09f94a5",
            bytes.toHex(),
        )
        assertEquals(reactions, (InnerPayload.decode(bytes) as Decoded.Ok).value)
        // 1 + 18 + 18 + 10 + 13 = 60 B: one 256 B packet with room to spare.
        assertEquals(60, bytes.size)
    }

    @Test
    fun anEmptyReactionSetRemovesAllAndEightLongEmojiStillFitOnePacket() {
        val none = InnerPayload.Reactions(id, id, 1, emptyList())
        assertEquals(none, (InnerPayload.decode(InnerPayload.encode(none)) as Decoded.Ok).value)

        val family = "👨‍👩‍👧‍👦" // 25 B
        val eight = listOf(family, "👍", "🔥", "😂", "❤️", "🎉", "👀", "🇬🇪")
        val bytes = InnerPayload.encode(InnerPayload.Reactions(id, id, 1, eight))
        assertTrue(bytes.size <= 192, "inner payloads up to 192 B go in one 256 B packet; this is ${bytes.size}")
    }

    @Test
    fun reactionsThatAreNotEmojiOrTooManyAreRejected() {
        assertFailsWith<IllegalArgumentException> { InnerPayload.Reactions(id, id, 1, listOf("ok")) }
        assertFailsWith<IllegalArgumentException> { InnerPayload.Reactions(id, id, 1, listOf("👍", "👍")) }
        assertFailsWith<IllegalArgumentException> { InnerPayload.Reactions(id, id, 1, List(9) { "👍".repeat(it + 1) }) }
        assertTrue(ReactionEmoji.isValid("1\uFE0F\u20E3"), "keycap one")
        assertFalse(ReactionEmoji.isValid(" "))
        assertFalse(ReactionEmoji.isValid("👍".repeat(9)), "36 B, over the limit")
    }

    /** A REACTIONS payload with any bytes as its entries, as a build with other emoji rules would write it. */
    private fun rawReactions(vararg entries: ByteArray, count: Int = entries.size): ByteArray {
        val list = entries.fold(byteArrayOf(count.toByte())) { all, e -> all + e.size.toByte() + e }
        return byteArrayOf(0x04) + Tlv.Writer()
            .put(0x81, id.toBytes()).put(0x82, id.toBytes()).put(0x83, ByteArray(7) + 1).put(0x84, list).toByteArray()
    }

    private fun decodeReactions(vararg entries: String) =
        (InnerPayload.decode(rawReactions(*entries.map { it.encodeToByteArray() }.toTypedArray())) as Decoded.Ok).value

    @Test
    fun eightOfTheLongestEmojiRoundTrip() {
        val tones = listOf("\uD83C\uDFFB", "\uD83C\uDFFC", "\uD83C\uDFFD", "\uD83C\uDFFE", "\uD83C\uDFFF")
        val kisses = tones.flatMap { woman -> tones.map { man -> "👩$woman\u200D❤\uFE0F\u200D💋\u200D👨$man" } }.take(8)
        assertTrue(kisses.all { it.encodeToByteArray().size == ReactionEmoji.MAX_BYTES })
        val set = InnerPayload.Reactions(id, id, 1, kisses)
        assertEquals(set, (InnerPayload.decode(InnerPayload.encode(set)) as Decoded.Ok).value)
    }

    @Test
    fun entriesThisBuildDoesNotKnowAreSkipped() {
        assertEquals(InnerPayload.Reactions(id, id, 1, listOf("👍")), decodeReactions("👍"), "the helper writes the format")

        val longest = "a".repeat(InnerPayload.MAX_REACTION_ENTRY_BYTES)
        for (unknown in listOf("hi", "привет", "\u202E", " ", "👍".repeat(8), longest, TAG_FLAG_THEN_EMOJI)) {
            assertEquals(InnerPayload.Reactions(id, id, 1, listOf("👍", "🔥"), skipped = 1), decodeReactions("👍", unknown, "🔥"))
            assertEquals(InnerPayload.Reactions(id, id, 1, emptyList(), skipped = 1), decodeReactions(unknown))
        }
        val eight = (0 until 8).map { it.toString() + longest.drop(1) }.toTypedArray()
        assertEquals(InnerPayload.Reactions(id, id, 1, emptyList(), skipped = 8), decodeReactions(*eight))
    }

    @Test
    fun reactionsWithABrokenStructureAreMalformed() {
        val thumb = "👍".encodeToByteArray()
        val broken = mapOf(
            "an entry over the bound" to rawReactions(ByteArray(InnerPayload.MAX_REACTION_ENTRY_BYTES + 1) { 'a'.code.toByte() }),
            "an empty entry" to rawReactions(thumb, ByteArray(0)),
            "not UTF-8" to rawReactions(thumb, byteArrayOf(0xF0.toByte(), 0x9F.toByte())),
            "the same entry twice" to rawReactions(thumb, thumb),
            "the same unknown entry twice" to rawReactions("hi".encodeToByteArray(), "hi".encodeToByteArray()),
            "nine entries" to rawReactions(*(1..9).map { byteArrayOf(('a' + it).code.toByte()) }.toTypedArray()),
            "cut" to rawReactions(thumb, count = 2),
            "bytes after the last emoji" to rawReactions(thumb, thumb, count = 1),
            "no emoji list" to rawReactions().let { it.copyOf(it.size - 3) },
        )
        for ((what, bytes) in broken) assertIs<Decoded.Malformed>(InnerPayload.decode(bytes), what)
    }

    @Test
    fun deleteMatchesTheGoldenBytes() {
        val event = MessageId(0x1111111111111111, 0x2222222222222222)
        val delete = InnerPayload.Delete(event, listOf(id))
        val bytes = InnerPayload.encode(delete)

        assertEquals(
            "09" + "8110" + "11111111111111112222222222222222" + "8210" + "0102030405060708090a0b0c0d0e0f10",
            bytes.toHex(),
        )
        assertEquals(delete, (InnerPayload.decode(bytes) as Decoded.Ok).value)
        // 1 + 18 + 18 = 37 B for one message.
        assertEquals(37, bytes.size)
    }

    @Test
    fun aDeleteNamesOneTo32DistinctMessages() {
        val many = List(32) { MessageId(it.toLong(), it.toLong()) }
        val delete = InnerPayload.Delete(id, many)
        assertEquals(delete, (InnerPayload.decode(InnerPayload.encode(delete)) as Decoded.Ok).value)
        assertFailsWith<IllegalArgumentException> { InnerPayload.Delete(id, emptyList()) }
        assertFailsWith<IllegalArgumentException> { InnerPayload.Delete(id, many + MessageId(99, 99)) }
        assertFailsWith<IllegalArgumentException> { InnerPayload.Delete(id, listOf(id, id)) }

        val one = InnerPayload.encode(InnerPayload.Delete(id, listOf(id)))
        val twice = one.copyOf(one.size - 18) + byteArrayOf(0x82.toByte(), 0x20) + one.copyOfRange(one.size - 16, one.size) +
            one.copyOfRange(one.size - 16, one.size)
        assertIs<Decoded.Malformed>(InnerPayload.decode(twice), "the same target twice")
        val cut = one.copyOf(one.size - 18) + byteArrayOf(0x82.toByte(), 0x0F) + one.copyOfRange(one.size - 16, one.size - 1)
        assertIs<Decoded.Malformed>(InnerPayload.decode(cut), "a target that is not 16 B")
        assertIs<Decoded.Malformed>(InnerPayload.decode(one.copyOf(one.size - 18)), "no targets")
        assertEquals(PeerCapabilities.DELETE, InnerPayload.featureOf(one))
    }

    @Test
    fun editMatchesTheGoldenBytes() {
        val edit = InnerPayload.Edit(MessageId(0x1111111111111111, 0x2222222222222222), id, version = 0x0102, text = "hi")
        val bytes = InnerPayload.encode(edit)

        assertEquals(
            "15" + "8110" + "11111111111111112222222222222222" + "8210" + "0102030405060708090a0b0c0d0e0f10" +
                "83080000000000000102" + "84026869",
            bytes.toHex(),
        )
        assertEquals(edit, (InnerPayload.decode(bytes) as Decoded.Ok).value)
        assertEquals(PeerCapabilities.EDIT, InnerPayload.featureOf(bytes))
    }

    @Test
    fun anEditHasUpTo4096BytesOfTextAndFieldsOfTheirExactSize() {
        val longest = InnerPayload.Edit(id, id, 1, "é".repeat(2_048))
        assertEquals(longest, (InnerPayload.decode(InnerPayload.encode(longest)) as Decoded.Ok).value)
        val none = InnerPayload.Edit(id, id, 1, "")
        assertEquals(none, (InnerPayload.decode(InnerPayload.encode(none)) as Decoded.Ok).value, "a photo without a caption")
        assertFailsWith<IllegalArgumentException> { InnerPayload.Edit(id, id, 1, "é".repeat(2_048) + "a") }

        fun edit(event: Int = 16, target: Int = 16, version: Int = 8, text: ByteArray? = byteArrayOf(0x41)): Decoded<InnerPayload> {
            val fields = Tlv.Writer().put(0x81, ByteArray(event)).put(0x82, ByteArray(target)).put(0x83, ByteArray(version))
            text?.let { fields.put(0x84, it) }
            return InnerPayload.decode(byteArrayOf(0x15) + fields.toByteArray())
        }
        assertIs<Decoded.Ok<InnerPayload>>(edit())
        for (size in listOf(0, 15, 17)) {
            assertIs<Decoded.Malformed>(edit(event = size), "event of $size B")
            assertIs<Decoded.Malformed>(edit(target = size), "target of $size B")
        }
        for (size in listOf(0, 7, 9)) assertIs<Decoded.Malformed>(edit(version = size), "version of $size B")
        assertIs<Decoded.Malformed>(edit(text = null), "no text")
        assertIs<Decoded.Malformed>(edit(text = ByteArray(4_097) { 0x41 }), "too long")
        assertIs<Decoded.Malformed>(edit(text = byteArrayOf(0xC3.toByte())), "not UTF-8")
        val ok = InnerPayload.encode(InnerPayload.Edit(id, id, 1, "a"))
        for (cut in 0 until ok.size) assertIs<Decoded.Malformed>(InnerPayload.decode(ok.copyOf(cut)), "cut at $cut")
        assertIs<Decoded.Malformed>(InnerPayload.decode(ok + byteArrayOf(0x85.toByte(), 0)), "an unknown critical field")
        assertIs<Decoded.Ok<InnerPayload>>(InnerPayload.decode(ok + byteArrayOf(0x05, 1, 0)), "an unknown optional one is skipped")
    }

    @Test
    fun randomBytesNeverThrow() {
        val random = Random(5)
        val codes = listOf(0x01, 0x02, 0x03, 0x04, 0x09, 0x0A, 0x15)
        repeat(30_000) {
            val bytes = random.nextBytes(random.nextInt(0, 301))
            if (bytes.isNotEmpty()) bytes[0] = codes[random.nextInt(codes.size)].toByte()
            roundTripIfDecoded(bytes)
        }
    }

    @Test
    fun damagedPayloadsOfEveryCodeNeverThrow() {
        val random = Random(6)
        val other = MessageId(9, 9)
        val valid = listOf(
            InnerPayload.PrivateMessage(id, 3, 0x0102, "hi ".repeat(60), replyTo = other, readUpTo = other),
            InnerPayload.DeliveryAck(List(32) { MessageId(it.toLong(), 1) }, readUpTo = other),
            InnerPayload.Read(id),
            InnerPayload.Reactions(id, other, 7, listOf("👍", "🔥", "👨‍👩‍👧", "🇬🇪", "1️⃣")),
            InnerPayload.Delete(id, List(32) { MessageId(it.toLong(), 2) }),
            InnerPayload.Typing(true),
            InnerPayload.Edit(id, other, 7, "né ".repeat(60)),
        ).map(InnerPayload::encode)
        assertEquals(listOf(0x01, 0x02, 0x03, 0x04, 0x09, 0x0A, 0x15), valid.map { it[0].toInt() })
        for (bytes in valid) {
            for (cut in 0..bytes.size) roundTripIfDecoded(bytes.copyOf(cut))
            repeat(3_000) {
                val damaged = bytes.copyOf()
                repeat(1 + random.nextInt(4)) {
                    val at = 1 + random.nextInt(damaged.size - 1)
                    damaged[at] = random.nextInt(256).toByte()
                }
                roundTripIfDecoded(if (random.nextBoolean()) damaged else damaged + random.nextBytes(random.nextInt(1, 301)))
            }
        }
    }

    /** Whatever decodes is a value the encoder takes back (no invariant broken by a hostile peer). */
    private fun roundTripIfDecoded(bytes: ByteArray) {
        val decoded = InnerPayload.decode(bytes)
        if (decoded is Decoded.Ok) InnerPayload.encode(decoded.value)
    }

    @Test
    fun readAndTypingMatchTheGoldenBytes() {
        val read = InnerPayload.encode(InnerPayload.Read(id))
        assertEquals("03" + "8110" + "0102030405060708090a0b0c0d0e0f10", read.toHex())
        assertEquals(19, read.size)
        assertEquals(InnerPayload.Read(id), (InnerPayload.decode(read) as Decoded.Ok).value)

        assertEquals("0a" + "8101" + "01", InnerPayload.encode(InnerPayload.Typing(true)).toHex())
        assertEquals("0a" + "8101" + "00", InnerPayload.encode(InnerPayload.Typing(false)).toHex())
        assertEquals(InnerPayload.Typing(false), (InnerPayload.decode(byteArrayOf(0x0A, 0x81.toByte(), 1, 0)) as Decoded.Ok).value)
        assertEquals(PeerCapabilities.READ, InnerPayload.featureOf(read))
        assertEquals(PeerCapabilities.TYPING, InnerPayload.featureOf(byteArrayOf(0x0A, 0x81.toByte(), 1, 1)))
    }

    @Test
    fun aReadMarkRidesOnAnAckAndAnOldBuildSkipsIt() {
        val ack = InnerPayload.DeliveryAck(listOf(MessageId(1, 2)), readUpTo = id)
        val bytes = InnerPayload.encode(ack)

        assertEquals(1 + 2 + 16 + 2 + 16, bytes.size)
        assertEquals("0610" + "0102030405060708090a0b0c0d0e0f10", bytes.toHex().takeLast(36))
        assertEquals(ack, (InnerPayload.decode(bytes) as Decoded.Ok).value)
        // The mark is an optional type, so a build that knows only the ids reads the same ack without it.
        val plain = InnerPayload.encode(InnerPayload.DeliveryAck(listOf(MessageId(1, 2))))
        assertEquals(plain.toHex(), bytes.toHex().dropLast(36))

        val message = InnerPayload.PrivateMessage(id, 1, 1, "x", readUpTo = MessageId(7, 8))
        assertEquals(message, (InnerPayload.decode(InnerPayload.encode(message)) as Decoded.Ok).value)
    }

    @Test
    fun badReadAndTypingPayloadsAreMalformed() {
        assertIs<Decoded.Malformed>(InnerPayload.decode(byteArrayOf(0x03)), "no mark")
        assertIs<Decoded.Malformed>(InnerPayload.decode(byteArrayOf(0x03, 0x81.toByte(), 2, 1, 2)), "short mark")
        assertIs<Decoded.Malformed>(InnerPayload.decode(byteArrayOf(0x0A, 0x81.toByte(), 1, 2)), "unknown state")
        assertIs<Decoded.Malformed>(InnerPayload.decode(byteArrayOf(0x0A)), "no state")
        assertIs<Decoded.Malformed>(
            InnerPayload.decode(byteArrayOf(0x02, 0x81.toByte(), 16) + ByteArray(16) + byteArrayOf(0x06, 3, 1, 2, 3)),
            "short read mark on an ack",
        )
    }

    private companion object {
        /** The England flag with a thumb where its cancel tag belongs: never one emoji. */
        const val TAG_FLAG_THEN_EMOJI =
            "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67👍"
    }

    private val partId = MessageId(0x1112131415161718, 0x191A1B1C1D1E1F20)
    private val hash = ByteArray(32) { it.toByte() }
    private val voice = InnerPayload.Voice(codec = 2, durationMs = 60_000, waveform = List(48) { it * 5 })

    private fun voiceNote(parts: Int = 12, size: Int = 93_000) = InnerPayload.MediaMessage(
        messageId = id,
        senderSeq = 0xFFFF_FFF0L,
        sentAtMs = 0x0102,
        mime = "audio/opus",
        size = size,
        parts = parts,
        sha256 = hash,
        voice = voice,
        replyTo = partId,
    )

    @Test
    fun aVoiceNoteMessageRoundTripsAndStaysSmall() {
        val bytes = InnerPayload.encode(voiceNote())

        assertEquals(voiceNote(), (InnerPayload.decode(bytes) as Decoded.Ok).value)
        assertTrue(bytes.size < 200, "the bubble's packet is small: ${bytes.size} B")
        assertEquals(InnerPayload.MEDIA_MESSAGE, bytes[0].toInt())
    }

    @Test
    fun aMediaPartRoundTripsUpTo8KiB() {
        val data = ByteArray(InnerPayload.MAX_PART_BYTES) { (it % 251).toByte() }
        val part = InnerPayload.MediaPart(partId, id, index = 15, data = data)
        val bytes = InnerPayload.encode(part)

        assertEquals(part, (InnerPayload.decode(bytes) as Decoded.Ok).value)
        assertFailsWith<IllegalArgumentException> { InnerPayload.MediaPart(partId, id, 0, data + 0) }
        assertFailsWith<IllegalArgumentException> { InnerPayload.MediaPart(partId, id, 16, byteArrayOf(1)) }
        assertFailsWith<IllegalArgumentException> { InnerPayload.MediaPart(partId, id, 0, ByteArray(0)) }
    }

    @Test
    fun sixtySecondsOfOpusFramesFitTheParts() {
        // 31 B for each 20 ms frame (length byte + 30 B): 3 000 frames.
        val size = 60_000 / 20 * 31
        assertTrue(size <= InnerPayload.MAX_PARTS * InnerPayload.MAX_PART_BYTES)
        assertEquals(12, (size + InnerPayload.MAX_PART_BYTES - 1) / InnerPayload.MAX_PART_BYTES)
    }

    @Test
    fun aVoiceNoteThatDoesNotAddUpIsRejected() {
        assertFailsWith<IllegalArgumentException>("more bytes than the parts hold") { voiceNote(parts = 1, size = 8_193) }
        assertFailsWith<IllegalArgumentException>("more parts than bytes") { voiceNote(parts = 4, size = 3) }
        assertFailsWith<IllegalArgumentException>("17 parts") { voiceNote(parts = 17, size = 100_000) }
        assertFailsWith<IllegalArgumentException>("audio without voice fields") {
            InnerPayload.MediaMessage(id, 1, 1, "audio/opus", 10, 1, hash)
        }
        assertFailsWith<IllegalArgumentException>("voice fields without audio") {
            InnerPayload.MediaMessage(id, 1, 1, "image/jpeg", 10, 1, hash, voice)
        }
        assertFailsWith<IllegalArgumentException> { InnerPayload.Voice(2, 60_001, listOf(1)) }
        assertFailsWith<IllegalArgumentException> { InnerPayload.Voice(0, 1_000, listOf(1)) }
        assertFailsWith<IllegalArgumentException> { InnerPayload.Voice(2, 1_000, List(65) { 0 }) }
    }

    @Test
    fun aDecodedVoiceNoteIsCheckedAsStrictlyAsAnEncodedOne() {
        val good = InnerPayload.encode(voiceNote())

        // parts byte (0x86 01 nn) set to 0, then to 17.
        val at = good.indexOfSequence(byteArrayOf(0x86.toByte(), 0x01, 12)) + 2
        assertIs<Decoded.Malformed>(InnerPayload.decode(good.copyOf().also { it[at] = 0 }), "no parts")
        assertIs<Decoded.Malformed>(InnerPayload.decode(good.copyOf().also { it[at] = 17 }), "17 parts")
        assertIs<Decoded.Malformed>(InnerPayload.decode(good.copyOf().also { it[at] = 1 }), "93 000 B in one part")
        assertIs<Decoded.Malformed>(InnerPayload.decode(good.copyOf(good.size - 5)), "cut")
    }

    @Test
    fun aPictureNeedsNoVoiceFieldsAndAnUnknownCodecIsKept() {
        val picture = InnerPayload.MediaMessage(id, 1, 1, "image/jpeg", 5_000, 1, hash)
        assertEquals(picture, (InnerPayload.decode(InnerPayload.encode(picture)) as Decoded.Ok).value)

        val newer = InnerPayload.MediaMessage(id, 1, 1, "audio/x-later", 10, 1, hash, InnerPayload.Voice(200, 1_000, listOf(7)))
        val decoded = (InnerPayload.decode(InnerPayload.encode(newer)) as Decoded.Ok).value as InnerPayload.MediaMessage
        assertEquals(200, decoded.voice?.codec, "the chat says an update is needed instead of failing")
    }

    @Test
    fun mediaNeedsTheVoiceFeature() {
        assertEquals(PeerCapabilities.VOICE, InnerPayload.featureOf(InnerPayload.encode(voiceNote())))
        assertEquals(PeerCapabilities.VOICE, InnerPayload.featureOf(InnerPayload.encode(InnerPayload.MediaPart(partId, id, 0, byteArrayOf(1)))))
        assertTrue(PeerCapabilities.SUPPORTED.has(PeerCapabilities.VOICE), "this build stores and plays voice notes")
        assertTrue(PeerCapabilities.SUPPORTED.has(PeerCapabilities.EDIT), "this build takes edits (ADR-048)")
    }

    private val picture = InnerPayload.Photo(1_280, 960, "LEHV6nWB2yk8pyo0adR*.7kCMdnj", "a caption", InnerPayload.Album(-5, index = 9, count = 10))

    private fun photoMessage(photo: InnerPayload.Photo? = picture) =
        InnerPayload.MediaMessage(id, 7, 9, InnerPayload.PHOTO_MIME, 131_072, 16, hash, replyTo = partId, readUpTo = partId, photo = photo)

    /** The optional fields of [photoMessage] replaced by [fields]. */
    private fun photoWith(vararg fields: Pair<Int, ByteArray>): Decoded<InnerPayload> = InnerPayload.decode(
        InnerPayload.encode(photoMessage(photo = null)) + Tlv.Writer().apply { fields.forEach { (type, value) -> put(type, value) } }.toByteArray(),
    )

    private val sides = 0x0B to byteArrayOf(5, 0, 3, 0xC0.toByte())
    private val blur = 0x0C to "LEHV6n".encodeToByteArray()

    @Test
    fun aPhotoRoundTripsWithAndWithoutItsCaptionAndAlbum() {
        for (photo in listOf(picture, picture.copy(caption = null), picture.copy(album = null), picture.copy(caption = "я".repeat(512), album = null))) {
            assertEquals(photoMessage(photo), (InnerPayload.decode(InnerPayload.encode(photoMessage(photo))) as Decoded.Ok).value)
        }
        assertFalse("a caption" in photoMessage().toString() + picture, "a caption is not logged")
    }

    @Test
    fun theFieldsOfAPhotoAreThoseOfTheAdr() {
        val decoded = (photoWith(sides, blur, 0x0D to "hi".encodeToByteArray(), 0x0E to ByteArray(8) { 1 } + byteArrayOf(2, 3)) as Decoded.Ok).value
        val expected = InnerPayload.Photo(1_280, 960, "LEHV6n", "hi", InnerPayload.Album(0x0101010101010101, 2, 3))
        assertEquals(expected, (decoded as InnerPayload.MediaMessage).photo)
        assertEquals(InnerPayload.encode(photoMessage(expected)).size, InnerPayload.encode(photoMessage(null)).size + 6 + 8 + 4 + 12)
    }

    @Test
    fun aPhotoWithAFieldOfAWrongSizeOrOutsideTheLimitsIsMalformed() {
        fun sides(vararg b: Int) = 0x0B to ByteArray(b.size) { b[it].toByte() }
        fun album(vararg place: Int) = 0x0E to ByteArray(8) + ByteArray(place.size) { place[it].toByte() }
        fun caption(size: Int) = 0x0D to ByteArray(size) { 'a'.code.toByte() }
        val bad = mapOf(
            "no blur" to listOf(sides), "no sides" to listOf(blur),
            "sides of 3 B" to listOf(sides(1, 0, 1), blur), "sides of 5 B" to listOf(sides(1, 0, 1, 0, 0), blur),
            "width 0" to listOf(sides(0, 0, 1, 0), blur), "height 0" to listOf(sides(1, 0, 0, 0), blur),
            "4 097 px" to listOf(sides(0x10, 1, 0, 1), blur), "65 535 px" to listOf(sides(0, 1, 0xFF, 0xFF), blur),
            "over 16 megapixels" to listOf(sides(0x10, 0, 0x10, 0), blur),
            "blur of 5 B" to listOf(sides, 0x0C to ByteArray(5) { 65 }), "blur of 41 B" to listOf(sides, 0x0C to ByteArray(41) { 65 }),
            "blur not ASCII" to listOf(sides, 0x0C to ByteArray(6) { -1 }), "blur with a space" to listOf(sides, 0x0C to ByteArray(6) { 32 }),
            "empty caption" to listOf(sides, blur, caption(0)), "long caption" to listOf(sides, blur, caption(1_025)),
            "caption not UTF-8" to listOf(sides, blur, 0x0D to byteArrayOf(-1)),
            "album of 9 B" to listOf(sides, blur, album(0)), "album of 11 B" to listOf(sides, blur, album(0, 1, 1)),
            "album of none" to listOf(sides, blur, album(0, 0)), "album of 11" to listOf(sides, blur, album(0, 11)),
            "after its album" to listOf(sides, blur, album(3, 3)), "twice" to listOf(sides, blur, blur),
        )
        for ((what, fields) in bad) assertIs<Decoded.Malformed>(photoWith(*fields.toTypedArray()), what)
        assertIs<Decoded.Ok<InnerPayload>>(photoWith(sides(0x10, 0, 0x0F, 0x42), blur, caption(1_024), album(9, 10)), "the limits themselves")
    }

    @Test
    fun whatANewerBuildAddsToAPhotoIsSkippedUnlessItIsCritical() {
        assertIs<Decoded.Ok<InnerPayload>>(photoWith(sides, blur, 0x0F to ByteArray(300)))
        assertIs<Decoded.Malformed>(photoWith(sides, blur, 0x8B to byteArrayOf(1)))
        // The photo fields are only for a photo: on any other content a later build may mean something else by them.
        val video = InnerPayload.encode(InnerPayload.MediaMessage(id, 1, 1, "video/mp4", 5_000, 1, hash)) + Tlv.Writer().put(0x0B, byteArrayOf(0, 0)).toByteArray()
        assertNull(((InnerPayload.decode(video) as Decoded.Ok).value as InnerPayload.MediaMessage).photo)
    }

    @Test
    fun aPhotoAndItsPartsNeedTheirOwnFeature() {
        assertEquals(PeerCapabilities.PHOTO, InnerPayload.featureOf(InnerPayload.encode(photoMessage()), photo = true))
        assertEquals(PeerCapabilities.PHOTO, InnerPayload.featureOf(InnerPayload.encode(InnerPayload.MediaPart(partId, id, 0, byteArrayOf(1))), photo = true))
        assertTrue(PeerCapabilities.SUPPORTED.has(PeerCapabilities.PHOTO), "this build shows photos")
    }

    private fun ByteArray.indexOfSequence(sequence: ByteArray): Int =
        (0..size - sequence.size).first { start -> sequence.indices.all { this[start + it] == sequence[it] } }
}
