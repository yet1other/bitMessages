package com.yet1other.bit.crypto

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CCKeyDerivationPBKDF
import platform.CoreCrypto.kCCPBKDF2
import platform.CoreCrypto.kCCPRFHmacAlgSHA512
import platform.CoreCrypto.kCCSuccess

@OptIn(ExperimentalForeignApi::class)
internal actual fun pbkdf2Sha512(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
    val out = ByteArray(64)
    val status = password.usePinned { secret ->
        salt.usePinned { salted ->
            out.usePinned { block ->
                CCKeyDerivationPBKDF(
                    kCCPBKDF2, secret.addressOf(0).reinterpret(), password.size.convert(), salted.addressOf(0).reinterpret(), salt.size.convert(),
                    kCCPRFHmacAlgSHA512, iterations.convert(), block.addressOf(0).reinterpret(), out.size.convert(),
                )
            }
        }
    }
    check(status == kCCSuccess) { "pbkdf2: $status" }
    return out
}
