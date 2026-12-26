package com.yet1other.bit

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import com.yet1other.bit.crypto.Ed25519
import com.yet1other.bit.crypto.HandshakeResult
import com.yet1other.bit.crypto.HandshakeStep
import com.yet1other.bit.crypto.KeyPair
import com.yet1other.bit.crypto.NoiseRole
import com.yet1other.bit.crypto.NoiseXxHandshake
import com.yet1other.bit.crypto.OpenResult
import com.yet1other.bit.crypto.PublicKeys
import com.yet1other.bit.crypto.Sha256
import com.yet1other.bit.crypto.Sha256Stream
import com.yet1other.bit.crypto.Sha512
import com.yet1other.bit.crypto.TransportCipher
import com.yet1other.bit.crypto.VerifyCode
import com.yet1other.bit.crypto.VerifyNumbers
import com.yet1other.bit.crypto.X25519

/**
 * Every use of the crypto provider on the minified build: Bouncy Castle finds its algorithms by class name, so one that R8 took out is
 * missing only when it is used. Known answers (RFCs, the cacophony vector of `core:crypto`), and new keys made on the device. It never
 * reads the keys of the app and prints only the names of the checks.
 */
class MinifiedCheck : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val results = checks.map { (name, check) ->
            name to runCatching { if (check()) null else "wrong answer" }.getOrElse { "${it::class.java.name}: ${it.message}" }
        }
        val failed = results.count { it.second != null }
        val lines = results.joinToString("\n") { (name, problem) -> if (problem == null) "ok      $name" else "FAILED  $name: $problem" }
        val verdict = if (failed == 0) "MINIFIED CHECK PASSED (${results.size})" else "MINIFIED CHECK FAILED ($failed of ${results.size})"
        finish(Activity.RESULT_OK, Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "\n$lines\n$verdict\n") })
    }

    private val checks: List<Pair<String, () -> Boolean>> = listOf(
        "SHA-256" to { Sha256.hash(ABC).hex() == SHA256_ABC },
        "SHA-256 piece by piece" to { Sha256Stream().apply { ABC.forEach { update(byteArrayOf(it)) } }.digest().hex() == SHA256_ABC },
        "SHA-512" to { Sha512.hash(ABC).hex() == SHA512_ABC },
        // RFC 4231, test case 2.
        "HMAC-SHA-256" to {
            Sha256.hmac("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray()).hex() ==
                "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
        },
        // RFC 7748, section 6.1.
        "X25519" to {
            val alice = X25519.keyPair("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a".bytes())
            val bob = "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f".bytes()
            X25519.dh(alice.privateKey, bob).hex() == "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742"
        },
        // RFC 8032, section 7.1, test 1.
        "Ed25519" to {
            val keys = Ed25519.keyPair("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60".bytes())
            val signature = Ed25519.sign(keys.privateKey, ByteArray(0))
            signature.hex() == ED25519_SIGNATURE && Ed25519.verify(keys.publicKey, ByteArray(0), signature) &&
                !Ed25519.verify(keys.publicKey, ABC, signature)
        },
        "PBKDF2, the check code" to {
            VerifyNumbers.checkCode(from(200, 16), PEER_A.fingerprint, PEER_B.fingerprint) == listOf("098B", "F13C")
        },
        "The safety number" to { VerifyNumbers.safetyNumber(PEER_A, PEER_B).take(3) == listOf("77115", "79574", "66169") },
        "A code to scan" to {
            // It ends in "0" (VerificationTest), so the last byte of the signature is another one with "1".
            val text = VerifyCode.text(from(0, 32), Ed25519.keyPair(from(1, 32)), from(200, 16))
            VerifyCode.read(text)?.oneTimeValue.contentEquals(from(200, 16)) && VerifyCode.read(text.dropLast(1) + "1") == null
        },
        "Noise XX, known answer" to {
            val initiator = X25519.keyPair("e61ef9919cde45dd5f82166404bd08e38bceb5dfdfded0a34c8df7ed542214d1".bytes())
            val responder = X25519.keyPair("4a3acbfdb163dec651dfa3194dece676d437029c62a408b4c5ea9114246e4893".bytes())
            val (one, other) = handshake(
                initiator,
                X25519.keyPair("893e28b9dc6ca8d611ab664754b8ceb7bac5117349a4439a6b0569da977c464a".bytes()),
                responder,
                X25519.keyPair("bbdb4cdbd309f1a1f2e1456967fe288cadd6f712d65dc7b7793d5e63da6b375b".bytes()),
                prologue = "4a6f686e2047616c74".bytes(),
                payloads = listOf(
                    "4c756477696720766f6e204d69736573".bytes(),
                    "4d757272617920526f746862617264".bytes(),
                    "462e20412e20486179656b".bytes(),
                ),
            )
            one.handshakeHash.hex() == "c8e5f64e846193be2a834104c2a009868d6c9f3bd3c186299888b488b2f1f58e" && talk(one, other)
        },
        "Noise XX with new keys" to {
            val (one, other) = handshake(
                X25519.generate(), X25519.generate(), X25519.generate(), X25519.generate(),
                prologue = ByteArray(0), payloads = List(3) { Ed25519.generate().publicKey },
            )
            one.handshakeHash.contentEquals(other.handshakeHash) && talk(one, other)
        },
    )

    /** All three messages, each payload read as it was written; the results of the initiator and the responder. */
    private fun handshake(
        initiator: KeyPair,
        initiatorEphemeral: KeyPair,
        responder: KeyPair,
        responderEphemeral: KeyPair,
        prologue: ByteArray,
        payloads: List<ByteArray>,
    ): Pair<HandshakeResult, HandshakeResult> {
        val sides = listOf(
            NoiseXxHandshake(NoiseRole.Initiator, initiator, prologue) to initiatorEphemeral,
            NoiseXxHandshake(NoiseRole.Responder, responder, prologue) to responderEphemeral,
        )
        val results = arrayOfNulls<HandshakeResult>(2)
        payloads.forEachIndexed { index, payload ->
            val writer = index % 2
            val (handshake, ephemeral) = sides[writer]
            val written = handshake.writeMessage(ephemeral) { payload } as? HandshakeStep.Write ?: error("message $index not written")
            val read = sides[1 - writer].first.readMessage(written.message) as? HandshakeStep.Read ?: error("message $index not read")
            check(read.payload.contentEquals(payload)) { "message $index changed" }
            written.result?.let { results[writer] = it }
            read.result?.let { results[1 - writer] = it }
        }
        return checkNotNull(results[0]) to checkNotNull(results[1])
    }

    /** Both ways, and a changed byte does not open. */
    private fun talk(one: HandshakeResult, other: HandshakeResult): Boolean {
        val a = TransportCipher(one.keys)
        val b = TransportCipher(other.keys)
        val there = b.open(a.seal(ABC)) as? OpenResult.Ok
        val back = a.open(b.seal(ABC)) as? OpenResult.Ok
        val changed = a.seal(ABC).also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        return there?.plaintext.contentEquals(ABC) && back?.plaintext.contentEquals(ABC) && b.open(changed) == OpenResult.Invalid
    }

    private companion object {
        val ABC = "abc".encodeToByteArray()
        const val SHA256_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        const val SHA512_ABC = "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a" +
            "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f"
        const val ED25519_SIGNATURE = "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
            "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"

        /** The people of VerificationTest. */
        val PEER_A = PublicKeys(from(0, 32), from(32, 32))
        val PEER_B = PublicKeys(from(64, 32), from(96, 32))

        fun from(first: Int, count: Int) = ByteArray(count) { (first + it).toByte() }

        fun String.bytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
