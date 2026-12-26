package com.yet1other.bit.crypto

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.ChaCha20Poly1305
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.whyoleg.cryptography.algorithms.HMAC
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.algorithms.SHA512
import dev.whyoleg.cryptography.algorithms.XDH

/** The platform provider: JDK + BouncyCastle on Android, CryptoKit on Apple (ADR-004). */
internal expect val platformProvider: CryptographyProvider

/** A raw key pair: 32-byte private and public keys (X25519 or Ed25519). */
class KeyPair(val privateKey: ByteArray, val publicKey: ByteArray) {
    init {
        require(privateKey.size == KEY_SIZE && publicKey.size == KEY_SIZE) { "keys are 32 bytes" }
    }

    /** Never prints key material (architecture §9.2). */
    override fun toString(): String = "KeyPair(***)"

    companion object {
        const val KEY_SIZE = 32
    }
}

/** X25519 (RFC 7748) on the platform provider. Blocking calls only: this module has no coroutines. */
object X25519 {
    private val xdh get() = platformProvider.get(XDH)

    /** A new key pair from the provider's secure random. */
    fun generate(): KeyPair {
        val pair = xdh.keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
        return KeyPair(
            pair.privateKey.encodeToByteArrayBlocking(XDH.PrivateKey.Format.RAW),
            pair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW),
        )
    }

    fun keyPair(privateKey: ByteArray): KeyPair {
        val private = xdh.privateKeyDecoder(XDH.Curve.X25519).decodeFromByteArrayBlocking(XDH.PrivateKey.Format.RAW, privateKey)
        return KeyPair(privateKey, private.getPublicKeyBlocking().encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW))
    }

    /** DH(private, public). Throws for an invalid or low-order public key; callers treat that as a failure. */
    fun dh(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        require(publicKey.size == KeyPair.KEY_SIZE) { "public key is 32 bytes" }
        val private = xdh.privateKeyDecoder(XDH.Curve.X25519).decodeFromByteArrayBlocking(XDH.PrivateKey.Format.RAW, privateKey)
        val public = xdh.publicKeyDecoder(XDH.Curve.X25519).decodeFromByteArrayBlocking(XDH.PublicKey.Format.RAW, publicKey)
        val shared = public.sharedSecretGenerator().generateSharedSecretToByteArrayBlocking(private)
        check(shared.any { it.toInt() != 0 }) { "low-order point" }
        return shared
    }
}

/** Ed25519 (RFC 8032) signing keys: the identity signing key of ADR-018. */
object Ed25519 {
    const val SIGNATURE_SIZE = 64
    private val eddsa get() = platformProvider.get(EdDSA)

    fun generate(): KeyPair {
        val pair = eddsa.keyPairGenerator(EdDSA.Curve.Ed25519).generateKeyBlocking()
        return KeyPair(
            pair.privateKey.encodeToByteArrayBlocking(EdDSA.PrivateKey.Format.RAW),
            pair.publicKey.encodeToByteArrayBlocking(EdDSA.PublicKey.Format.RAW),
        )
    }

    fun keyPair(privateKey: ByteArray): KeyPair {
        val private = eddsa.privateKeyDecoder(EdDSA.Curve.Ed25519).decodeFromByteArrayBlocking(EdDSA.PrivateKey.Format.RAW, privateKey)
        return KeyPair(privateKey, private.getPublicKeyBlocking().encodeToByteArrayBlocking(EdDSA.PublicKey.Format.RAW))
    }

    fun sign(privateKey: ByteArray, data: ByteArray): ByteArray =
        eddsa.privateKeyDecoder(EdDSA.Curve.Ed25519).decodeFromByteArrayBlocking(EdDSA.PrivateKey.Format.RAW, privateKey)
            .signatureGenerator().generateSignatureBlocking(data)

    /** False for a bad signature or a key that does not decode. Never throws. */
    fun verify(publicKey: ByteArray, data: ByteArray, signature: ByteArray): Boolean = runCatching {
        if (publicKey.size != KeyPair.KEY_SIZE || signature.size != SIGNATURE_SIZE) return false
        eddsa.publicKeyDecoder(EdDSA.Curve.Ed25519).decodeFromByteArrayBlocking(EdDSA.PublicKey.Format.RAW, publicKey)
            .signatureVerifier().tryVerifySignatureBlocking(data, signature)
    }.getOrDefault(false)
}

/** SHA-256 and HMAC-SHA256. */
object Sha256 {
    const val SIZE = 32

    fun hash(data: ByteArray): ByteArray = platformProvider.get(SHA256).hasher().hashBlocking(data)

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        platformProvider.get(HMAC).keyDecoder(SHA256).decodeFromByteArrayBlocking(HMAC.Key.Format.RAW, key)
            .signatureGenerator().generateSignatureBlocking(data)
}

object Sha512 {
    fun hash(data: ByteArray): ByteArray = platformProvider.get(SHA512).hasher().hashBlocking(data)
}

/**
 * PBKDF2-HMAC-SHA512 (RFC 8018), its first block of 64 bytes. Not the library's: on Android it takes the password as UTF-8 text only, and CryptoKit
 * has none.
 */
internal expect fun pbkdf2Sha512(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray

/** ChaCha20-Poly1305 (RFC 8439) with a caller-chosen 12-byte nonce, as Noise uses it. */
object ChaChaPoly {
    const val TAG_SIZE = 16
    private val aead get() = platformProvider.get(ChaCha20Poly1305)

    /** ciphertext ‖ tag. */
    fun seal(key: ByteArray, nonce: ByteArray, ad: ByteArray, plaintext: ByteArray): ByteArray =
        aead.keyDecoder().decodeFromByteArrayBlocking(ChaCha20Poly1305.Key.Format.RAW, key)
            .cipher().encryptWithIvBlocking(nonce, plaintext, ad)

    /** The plaintext, or null when the tag does not match. Never throws. */
    fun open(key: ByteArray, nonce: ByteArray, ad: ByteArray, ciphertext: ByteArray): ByteArray? = runCatching {
        if (ciphertext.size < TAG_SIZE) return null
        aead.keyDecoder().decodeFromByteArrayBlocking(ChaCha20Poly1305.Key.Format.RAW, key)
            .cipher().decryptWithIvBlocking(nonce, ciphertext, ad)
    }.getOrNull()
}

/** SHA-256 of something read piece by piece, such as a file. [digest] ends it. */
class Sha256Stream {
    private val function = platformProvider.get(SHA256).hasher().createHashFunction()

    fun update(data: ByteArray) = function.update(data)

    fun digest(): ByteArray = function.use { it.hashToByteArray() }
}
