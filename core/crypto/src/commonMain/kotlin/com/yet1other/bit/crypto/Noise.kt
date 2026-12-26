package com.yet1other.bit.crypto

/**
 * `Noise_XX_25519_ChaChaPoly_SHA256` (Noise spec rev. 34, ADR-004): one handshake, a pure state machine.
 *
 * ```
 * -> e
 * <- e, ee, s, es
 * -> s, se
 * ```
 *
 * Ephemeral keys are passed in, so tests can fix them; production passes [X25519.generate]. Each payload of a
 * written message is produced by a function of the handshake hash right before the payload is encrypted, so
 * the payload can sign that hash (ADR-029); [HandshakeStep.Read.hashBeforePayload] gives the reader the same
 * value.
 */
class NoiseXxHandshake private constructor(
    val role: NoiseRole,
    private val local: KeyPair,
    private val symmetric: SymmetricState,
) {
    constructor(role: NoiseRole, local: KeyPair, prologue: ByteArray) :
        this(role, local, SymmetricState(PROTOCOL_NAME).apply { mixHash(prologue) })

    private var ephemeral: KeyPair? = null
    private var remoteEphemeral: ByteArray? = null
    private var remoteStatic: ByteArray? = null
    private var message = 0
    private var failed = false

    /** The peer's static key once a message carrying it was read (message 2 for the initiator, 3 for the responder). */
    val remoteStaticKey: ByteArray? get() = remoteStatic?.copyOf()

    /** True when it is this side's turn to write. */
    val canWrite: Boolean get() = !failed && message < 3 && isMine(message)

    /**
     * The same handshake at the same point. A failed read ends a handshake, so a message that may be forged is
     * read on a copy. Never write on both.
     */
    fun copy(): NoiseXxHandshake = NoiseXxHandshake(role, local, symmetric.copy()).also {
        it.ephemeral = ephemeral
        it.remoteEphemeral = remoteEphemeral
        it.remoteStatic = remoteStatic
        it.message = message
        it.failed = failed
    }

    fun writeMessage(ephemeral: KeyPair, payload: (hashBeforePayload: ByteArray) -> ByteArray): HandshakeStep {
        if (!canWrite) return fail(HandshakeFailure.State)
        return try {
            val out = ArrayList<ByteArray>()
            when (message) {
                0 -> { // initiator: e
                    writeEphemeral(ephemeral, out)
                }
                1 -> { // responder: e, ee, s, es
                    writeEphemeral(ephemeral, out)
                    symmetric.mixKey(X25519.dh(this.ephemeral!!.privateKey, remoteEphemeral!!))
                    out += symmetric.encryptAndHash(local.publicKey)
                    symmetric.mixKey(X25519.dh(local.privateKey, remoteEphemeral!!))
                }
                2 -> { // initiator: s, se
                    out += symmetric.encryptAndHash(local.publicKey)
                    symmetric.mixKey(X25519.dh(local.privateKey, remoteEphemeral!!))
                }
            }
            out += symmetric.encryptAndHash(payload(symmetric.handshakeHash()))
            message++
            HandshakeStep.Write(out.concat(), resultIfDone())
        } catch (e: Exception) {
            fail(HandshakeFailure.Crypto)
        }
    }

    fun readMessage(bytes: ByteArray): HandshakeStep {
        if (failed || message >= 3 || isMine(message)) return fail(HandshakeFailure.State)
        return try {
            var at = 0
            fun take(n: Int): ByteArray {
                if (bytes.size - at < n) throw MalformedHandshake()
                return bytes.copyOfRange(at, at + n).also { at += n }
            }
            when (message) {
                0 -> { // responder reads: e
                    readEphemeral(take(DH_LEN))
                }
                1 -> { // initiator reads: e, ee, s, es
                    readEphemeral(take(DH_LEN))
                    symmetric.mixKey(X25519.dh(ephemeral!!.privateKey, remoteEphemeral!!))
                    remoteStatic = symmetric.decryptAndHash(take(DH_LEN + ChaChaPoly.TAG_SIZE)) ?: return fail(HandshakeFailure.Decrypt)
                    symmetric.mixKey(X25519.dh(ephemeral!!.privateKey, remoteStatic!!))
                }
                2 -> { // responder reads: s, se
                    remoteStatic = symmetric.decryptAndHash(take(DH_LEN + ChaChaPoly.TAG_SIZE)) ?: return fail(HandshakeFailure.Decrypt)
                    symmetric.mixKey(X25519.dh(ephemeral!!.privateKey, remoteStatic!!))
                }
            }
            val hashBeforePayload = symmetric.handshakeHash()
            val payload = symmetric.decryptAndHash(bytes.copyOfRange(at, bytes.size)) ?: return fail(HandshakeFailure.Decrypt)
            message++
            HandshakeStep.Read(payload, hashBeforePayload, resultIfDone())
        } catch (e: MalformedHandshake) {
            fail(HandshakeFailure.Malformed)
        } catch (e: Exception) {
            fail(HandshakeFailure.Crypto)
        }
    }

    /**
     * Ends the handshake and zeroes its secrets: our ephemeral private key and the keys mixed so far, also those of every
     * [copy] (they share the arrays). The identity key stays: it is the caller's.
     */
    fun destroy() {
        failed = true
        ephemeral?.privateKey?.fill(0)
        symmetric.destroy()
    }

    private fun writeEphemeral(e: KeyPair, out: MutableList<ByteArray>) {
        ephemeral = e
        out += e.publicKey
        symmetric.mixHash(e.publicKey)
    }

    private fun readEphemeral(e: ByteArray) {
        remoteEphemeral = e
        symmetric.mixHash(e)
    }

    private fun resultIfDone(): HandshakeResult? {
        if (message < 3) return null
        val (initiatorToResponder, responderToInitiator) = symmetric.split()
        val keys = if (role == NoiseRole.Initiator) {
            TransportKeys(send = initiatorToResponder, receive = responderToInitiator)
        } else {
            TransportKeys(send = responderToInitiator, receive = initiatorToResponder)
        }
        return HandshakeResult(remoteStatic!!, keys, symmetric.handshakeHash())
    }

    /** Message 0 and 2 are the initiator's, message 1 the responder's. */
    private fun isMine(index: Int) = (index % 2 == 0) == (role == NoiseRole.Initiator)

    private fun fail(reason: HandshakeFailure): HandshakeStep.Failed {
        failed = true
        return HandshakeStep.Failed(reason)
    }

    private class MalformedHandshake : Exception()

    companion object {
        const val PROTOCOL_NAME = "Noise_XX_25519_ChaChaPoly_SHA256"
        const val DH_LEN = 32
    }
}

enum class NoiseRole { Initiator, Responder }

enum class HandshakeFailure { State, Malformed, Decrypt, Crypto }

sealed interface HandshakeStep {
    /** [result] is set once the handshake is complete (after message 3). */
    class Write(val message: ByteArray, val result: HandshakeResult?) : HandshakeStep
    class Read(val payload: ByteArray, val hashBeforePayload: ByteArray, val result: HandshakeResult?) : HandshakeStep
    data class Failed(val reason: HandshakeFailure) : HandshakeStep
}

class HandshakeResult(val remoteStatic: ByteArray, val keys: TransportKeys, val handshakeHash: ByteArray)

/** The two transport keys after Split(). */
class TransportKeys(val send: ByteArray, val receive: ByteArray) {
    override fun toString(): String = "TransportKeys(***)"
}

/** Noise CipherState for the handshake (implicit nonces; transport uses [TransportCipher]). */
internal class CipherState {
    private var key: ByteArray? = null
    private var nonce = 0L

    fun initializeKey(k: ByteArray) {
        key = k
        nonce = 0
    }

    fun encryptWithAd(ad: ByteArray, plaintext: ByteArray): ByteArray {
        val k = key ?: return plaintext
        return ChaChaPoly.seal(k, noiseNonce(nonce++), ad, plaintext)
    }

    fun decryptWithAd(ad: ByteArray, ciphertext: ByteArray): ByteArray? {
        val k = key ?: return ciphertext
        val plaintext = ChaChaPoly.open(k, noiseNonce(nonce), ad, ciphertext) ?: return null
        nonce++
        return plaintext
    }

    fun destroy() {
        key?.fill(0)
    }

    fun copy(): CipherState = CipherState().also {
        it.key = key
        it.nonce = nonce
    }
}

/** The arrays are replaced, never changed in place, so a [copy] can share them; only [destroy] writes to them. */
internal class SymmetricState private constructor(
    private val cipher: CipherState,
    private var chainingKey: ByteArray,
    private var hash: ByteArray,
) {
    constructor(protocolName: String) : this(CipherState(), initialHash(protocolName), initialHash(protocolName))

    fun copy(): SymmetricState = SymmetricState(cipher.copy(), chainingKey, hash)

    fun destroy() {
        chainingKey.fill(0)
        cipher.destroy()
    }

    fun handshakeHash(): ByteArray = hash.copyOf()

    fun mixKey(inputKeyMaterial: ByteArray) {
        val (ck, tempK) = hkdf2(chainingKey, inputKeyMaterial)
        chainingKey = ck
        cipher.initializeKey(tempK)
    }

    fun mixHash(data: ByteArray) {
        hash = Sha256.hash(hash + data)
    }

    fun encryptAndHash(plaintext: ByteArray): ByteArray =
        cipher.encryptWithAd(hash, plaintext).also { mixHash(it) }

    fun decryptAndHash(ciphertext: ByteArray): ByteArray? =
        cipher.decryptWithAd(hash, ciphertext)?.also { mixHash(ciphertext) }

    /** (initiator → responder, responder → initiator). */
    fun split(): Pair<ByteArray, ByteArray> = hkdf2(chainingKey, ByteArray(0))

    private companion object {
        fun initialHash(protocolName: String): ByteArray {
            val name = protocolName.encodeToByteArray()
            return if (name.size <= Sha256.SIZE) name.copyOf(Sha256.SIZE) else Sha256.hash(name)
        }
    }
}

/** Noise HKDF with two outputs (HMAC-SHA256). */
internal fun hkdf2(chainingKey: ByteArray, inputKeyMaterial: ByteArray): Pair<ByteArray, ByteArray> {
    val temp = Sha256.hmac(chainingKey, inputKeyMaterial)
    val out1 = Sha256.hmac(temp, byteArrayOf(1))
    val out2 = Sha256.hmac(temp, out1 + byteArrayOf(2))
    return out1 to out2
}

/** ChaChaPoly nonce in Noise: 32 bits of zeros, then the 64-bit counter little-endian. */
internal fun noiseNonce(n: Long): ByteArray = ByteArray(12).also { nonce ->
    for (i in 0 until 8) nonce[4 + i] = (n ushr (8 * i)).toByte()
}

private fun List<ByteArray>.concat(): ByteArray {
    val out = ByteArray(sumOf { it.size })
    var at = 0
    for (part in this) {
        part.copyInto(out, at)
        at += part.size
    }
    return out
}
