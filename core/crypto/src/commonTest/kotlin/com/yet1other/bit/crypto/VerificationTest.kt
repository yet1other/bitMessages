package com.yet1other.bit.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.measureTime

/** The vectors come from Python (hashlib, hmac, cryptography), not from this code. */
class VerificationTest {
    private val a = PublicKeys(bytes(0, 32), bytes(32, 32))
    private val b = PublicKeys(bytes(64, 32), bytes(96, 32))
    private val value = bytes(200, 16)
    private val signing = Ed25519.keyPair(bytes(1, 32))

    private fun bytes(from: Int, count: Int) = ByteArray(count) { (from + it).toByte() }

    @Test
    fun base45OfTheRfc() {
        val vectors = mapOf("AB" to "BB8", "Hello!!" to "%69 VD92EX0", "base-45" to "UJCLQE7W581", "ietf!" to "QED8WEX0", "" to "")
        for ((plain, text) in vectors) {
            assertEquals(text, Base45.encode(plain.encodeToByteArray()))
            assertContentEquals(plain.encodeToByteArray(), Base45.decode(text))
        }
        assertContentEquals(byteArrayOf(-1, -1), Base45.decode("FGW"))
    }

    @Test
    fun base45RefusesWhatStandsForNoBytes() {
        // GGW and ::: are over 65 535, :: is over 255, then lengths and characters nobody makes.
        for (text in listOf("GGW", ":::", "::", "B", "BB8B", "bb8", "BB_", "B\u00008", "ÄB8", "BB\n")) assertNull(Base45.decode(text), text)
    }

    @Test
    fun theCheckCodeIsTheSameOnBothPhones() {
        assertEquals(listOf("098B", "F13C"), VerifyNumbers.checkCode(value, a.fingerprint, b.fingerprint))
        assertEquals(listOf("098B", "F13C"), VerifyNumbers.checkCode(value, b.fingerprint, a.fingerprint))
        assertEquals(listOf("663A", "2A3D"), VerifyNumbers.checkCode(bytes(201, 16), a.fingerprint, b.fingerprint))
        println("check code: ${measureTime { VerifyNumbers.checkCode(value, a.fingerprint, b.fingerprint) }}")
    }

    /** The password is any bytes, no text: from 128 on they are no UTF-8. */
    @Test
    fun pbkdf2TakesBytes() {
        assertEquals("f3a1da2b0ea445b853dfa1cf1658e2595ec71f82a4a0b0cb9c64fae4d23ef8a32e16e6da45fc7c4172342f1db0af3da4edcd7c86890a5ff1b9d5961700650c25", pbkdf2Sha512(bytes(128, 87), bytes(1, 16), 3).toHexString())
    }

    @Test
    fun theSafetyNumberIsTheSameOnBothPhones() {
        val expected = listOf("77115", "79574", "66169", "63051", "19093", "91374", "04841", "15446", "61677", "72534", "68461", "80325")
        assertEquals(expected, VerifyNumbers.safetyNumber(a, b))
        assertEquals(expected, VerifyNumbers.safetyNumber(b, a))
        assertNotEquals(expected, VerifyNumbers.safetyNumber(a, PublicKeys(b.noiseKey, a.signingKey)))
    }

    @Test
    fun theFingerprintIsEightGroups() {
        assertEquals("99E6 8D59 38E7 683E 2590 44C0 0640 14B0", VerifyNumbers.fingerprint(a.fingerprint).joinToString(" "))
        assertEquals(Fingerprint.display(a.fingerprint), VerifyNumbers.fingerprint(a.fingerprint).joinToString(" "))
    }

    @Test
    fun aCodeMadeElsewhereIsRead() {
        val code = assertNotNull(VerifyCode.read(KNOWN))
        assertContentEquals(a.noiseKey, code.noiseKey)
        assertContentEquals(signing.publicKey, code.signingKey)
        assertContentEquals(value, code.oneTimeValue)
        assertContentEquals(Fingerprint.of(a.noiseKey, signing.publicKey), code.fingerprint)
    }

    @Test
    fun aCodeOfOursIsRead() {
        val text = VerifyCode.text(a.noiseKey, signing, value)
        assertEquals(222, text.length)
        val code = assertNotNull(VerifyCode.read(text))
        assertContentEquals(a.noiseKey, code.noiseKey)
        assertContentEquals(value, code.oneTimeValue)
        assertFalse(value.toHexString() in code.toString())
    }

    private fun raw(change: ByteArray.() -> Unit = {}) = "BM1:" + Base45.encode(Base45.decode(KNOWN.drop(4))!!.apply(change))

    /** Every byte is covered: the version, both keys, V and the signature itself. */
    @Test
    fun oneChangedBitAnywhereIsNoCode() {
        assertEquals(KNOWN, raw())
        for (i in 0 until 145) assertNull(VerifyCode.read(raw { this[i] = (this[i].toInt() xor 1).toByte() }), "byte $i")
    }

    @Test
    fun aSignatureForAnotherPurposeOrOfAnotherKeyIsNoCode() {
        val signed = Base45.decode(KNOWN.drop(4))!!.copyOf(81)
        val other = Ed25519.keyPair(bytes(2, 32))
        fun with(signature: ByteArray) = "BM1:" + Base45.encode(signed + signature)
        assertNotNull(VerifyCode.read(with(Ed25519.sign(signing.privateKey, "bitmessage/verify/1".encodeToByteArray() + signed))))
        assertNull(VerifyCode.read(with(Ed25519.sign(signing.privateKey, signed))))
        assertNull(VerifyCode.read(with(Ed25519.sign(signing.privateKey, "bitmessage/bind/1".encodeToByteArray() + signed))))
        assertNull(VerifyCode.read(with(Ed25519.sign(other.privateKey, "bitmessage/verify/1".encodeToByteArray() + signed))))
    }

    @Test
    fun otherTextsAreNoCode() {
        val body = Base45.decode(KNOWN.drop(4))!!
        val texts = listOf(
            "", "BM1:", "https://example.org", KNOWN.drop(4), KNOWN.dropLast(1), KNOWN + "0", KNOWN + "00", " $KNOWN", "$KNOWN\n",
            KNOWN.replaceFirst("BM1", "BM2"), KNOWN.lowercase(), "BM1:" + "0".repeat(218), "BM1:" + ":".repeat(218), "x".repeat(222),
            "BM1:" + Base45.encode(body.copyOf(144)), "BM1:" + Base45.encode(body + 0), "BM1:" + "0".repeat(100_000), "\uD83D".repeat(222),
        )
        for (text in texts) assertNull(VerifyCode.read(text), text.take(20))
    }

    private companion object {
        /** Noise key 0..31, signing key of the seed 1..32, V 200..215. */
        const val KNOWN = "BM1:V50X507H0QS00+0J61%H1CT1V+1572OI2/T2H-2 73AJ3TU32:3R-M**5E5T/MVRBFPH2NJLB8LE:33K7*-I4DRRYSJL14Q0FXC/MPHYP 0QACQTNQ3ZQM1RWARA" +
            ":V6YS1H2J%IDCWJCKCVT7G9X-DC V.ZI+FP:NT\$-S-\$JD/CEC7W\$ISVS.-P 14\$2SEPPO3H%FV7S4C:V%GEXW7D8QT5F20"
    }
}
