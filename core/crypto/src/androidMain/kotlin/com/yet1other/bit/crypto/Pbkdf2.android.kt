package com.yet1other.bit.crypto

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

internal actual fun pbkdf2Sha512(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
    val mac = Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(password, "HmacSHA512")) }
    val block = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
    val sum = block.copyOf()
    repeat(iterations - 1) {
        mac.update(block)
        mac.doFinal(block, 0)
        for (i in sum.indices) sum[i] = sum[i] xor block[i]
    }
    return sum
}
