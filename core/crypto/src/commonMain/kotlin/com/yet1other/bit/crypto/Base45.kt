package com.yet1other.bit.crypto

/** Base45 of RFC 9285: bytes in the characters of the alphanumeric mode of a QR code, so the code stays small although it holds text. */
internal object Base45 {
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

    fun encode(bytes: ByteArray): String = buildString(bytes.size / 2 * 3 + 2) {
        for (i in bytes.indices step 2) {
            val last = i == bytes.lastIndex
            var value = bytes[i].toInt() and 0xFF
            if (!last) value = (value shl 8) or (bytes[i + 1].toInt() and 0xFF)
            repeat(if (last) 2 else 3) {
                append(ALPHABET[value % 45])
                value /= 45
            }
        }
    }

    /** Null for anything [encode] does not make: another character, a length or a group that stands for no bytes. */
    fun decode(text: String): ByteArray? {
        if (text.length % 3 == 1) return null
        val bytes = ByteArray(text.length / 3 * 2 + text.length % 3 / 2)
        var at = 0
        for (i in text.indices step 3) {
            val group = text.substring(i, minOf(i + 3, text.length))
            val value = group.foldRight(0) { char, all ->
                val digit = ALPHABET.indexOf(char)
                if (digit < 0) return null
                all * 45 + digit
            }
            if (group.length == 3) {
                if (value > 0xFFFF) return null
                bytes[at++] = (value ushr 8).toByte()
            } else if (value > 0xFF) {
                return null
            }
            bytes[at++] = value.toByte()
        }
        return bytes
    }
}
