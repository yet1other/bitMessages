package com.yet1other.bit.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Runs on the JVM (JDK + BouncyCastle) and on the iOS simulator (CryptoKit): the same vectors pass on both. */
class NoiseXxTest {

    @Test
    fun cacophonyVectorHandshakeAndTransport() {
        val v = CacophonyXx
        val initiator = NoiseXxHandshake(NoiseRole.Initiator, X25519.keyPair(v.INIT_STATIC.hex()), v.PROLOGUE.hex())
        val responder = NoiseXxHandshake(NoiseRole.Responder, X25519.keyPair(v.RESP_STATIC.hex()), v.PROLOGUE.hex())
        val ephemerals = listOf(v.INIT_EPHEMERAL, v.RESP_EPHEMERAL, v.INIT_EPHEMERAL).map { X25519.keyPair(it.hex()) }

        var initiatorResult: HandshakeResult? = null
        var responderResult: HandshakeResult? = null
        for (i in 0 until 3) {
            val (payload, ciphertext) = v.MESSAGES[i]
            val (writer, reader) = if (i % 2 == 0) initiator to responder else responder to initiator
            val written = assertIs<HandshakeStep.Write>(writer.writeMessage(ephemerals[i]) { payload.hex() })
            assertEquals(ciphertext, written.message.toHexString(), "handshake message $i")
            val read = assertIs<HandshakeStep.Read>(reader.readMessage(written.message))
            assertEquals(payload, read.payload.toHexString(), "handshake payload $i")
            if (i % 2 == 0) {
                initiatorResult = written.result ?: initiatorResult
                responderResult = read.result ?: responderResult
            } else {
                responderResult = written.result ?: responderResult
                initiatorResult = read.result ?: initiatorResult
            }
        }
        val init = assertNotNull(initiatorResult)
        val resp = assertNotNull(responderResult)
        assertEquals(v.HANDSHAKE_HASH, init.handshakeHash.toHexString())
        assertEquals(v.HANDSHAKE_HASH, resp.handshakeHash.toHexString())
        assertContentEquals(X25519.keyPair(v.RESP_STATIC.hex()).publicKey, init.remoteStatic)
        assertContentEquals(X25519.keyPair(v.INIT_STATIC.hex()).publicKey, resp.remoteStatic)

        // Transport: the explicit nonce is our prefix; the rest is the Noise transport ciphertext.
        val initCipher = TransportCipher(init.keys)
        val respCipher = TransportCipher(resp.keys)
        for (i in 3 until v.MESSAGES.size) {
            val (payload, ciphertext) = v.MESSAGES[i]
            val (sender, receiver) = if (i % 2 == 0) initCipher to respCipher else respCipher to initCipher
            val sealed = sender.seal(payload.hex())
            assertEquals(ciphertext, sealed.copyOfRange(TransportCipher.NONCE_SIZE, sealed.size).toHexString(), "transport $i")
            assertEquals(payload, assertIs<OpenResult.Ok>(receiver.open(sealed)).plaintext.toHexString())
        }
    }

    @Test
    fun aDestroyedHandshakeHasNoKeysLeftAlsoInItsCopies() {
        val local = X25519.generate()
        val alice = NoiseXxHandshake(NoiseRole.Initiator, local, ByteArray(0))
        val bob = NoiseXxHandshake(NoiseRole.Responder, X25519.generate(), ByteArray(0))
        val (ea, eb) = X25519.generate() to X25519.generate()
        val m1 = assertIs<HandshakeStep.Write>(alice.writeMessage(ea) { ByteArray(0) })
        assertIs<HandshakeStep.Read>(bob.readMessage(m1.message))
        val m2 = assertIs<HandshakeStep.Write>(bob.writeMessage(eb) { ByteArray(0) })
        val copy = alice.copy()
        assertIs<HandshakeStep.Read>(alice.copy().readMessage(m2.message), "it opens before")

        alice.destroy()
        bob.destroy()

        assertContentEquals(ByteArray(KeyPair.KEY_SIZE), ea.privateKey)
        assertContentEquals(ByteArray(KeyPair.KEY_SIZE), eb.privateKey)
        assertFalse(local.privateKey.all { it == 0.toByte() }, "the identity key is the caller's")
        assertEquals(HandshakeFailure.State, assertIs<HandshakeStep.Failed>(alice.readMessage(m2.message)).reason)
        assertEquals(HandshakeFailure.Decrypt, assertIs<HandshakeStep.Failed>(copy.readMessage(m2.message)).reason)
    }

    @Test
    fun aHandshakeWithBindSignaturesRoundTrips() {
        val aliceStatic = X25519.generate()
        val bobStatic = X25519.generate()
        val aliceSigning = Ed25519.generate()
        val bobSigning = Ed25519.generate()
        val prologue = "bitmessage/noise/1".encodeToByteArray() + byteArrayOf(1)
        val alice = NoiseXxHandshake(NoiseRole.Initiator, aliceStatic, prologue)
        val bob = NoiseXxHandshake(NoiseRole.Responder, bobStatic, prologue)

        val m1 = assertIs<HandshakeStep.Write>(alice.writeMessage(X25519.generate()) { ByteArray(0) })
        assertIs<HandshakeStep.Read>(bob.readMessage(m1.message))
        val m2 = assertIs<HandshakeStep.Write>(bob.writeMessage(X25519.generate()) { h -> IdentityProof.sign(bobSigning.privateKey, h) })
        val r2 = assertIs<HandshakeStep.Read>(alice.readMessage(m2.message))
        assertTrue(IdentityProof.verify(bobSigning.publicKey, r2.hashBeforePayload, r2.payload), "Bob's binding")
        assertFalse(IdentityProof.verify(aliceSigning.publicKey, r2.hashBeforePayload, r2.payload), "wrong key")
        val m3 = assertIs<HandshakeStep.Write>(alice.writeMessage(X25519.generate()) { h -> IdentityProof.sign(aliceSigning.privateKey, h) })
        val r3 = assertIs<HandshakeStep.Read>(bob.readMessage(m3.message))
        assertTrue(IdentityProof.verify(aliceSigning.publicKey, r3.hashBeforePayload, r3.payload), "Alice's binding")

        val a = assertNotNull(m3.result)
        val b = assertNotNull(r3.result)
        assertContentEquals(a.handshakeHash, b.handshakeHash)
        assertContentEquals(bobStatic.publicKey, a.remoteStatic)
        assertContentEquals(aliceStatic.publicKey, b.remoteStatic)
        val text = "hello".encodeToByteArray()
        assertContentEquals(text, assertIs<OpenResult.Ok>(TransportCipher(b.keys).open(TransportCipher(a.keys).seal(text))).plaintext)
    }

    @Test
    fun aTamperedOrOutOfTurnMessageFails() {
        val alice = NoiseXxHandshake(NoiseRole.Initiator, X25519.generate(), ByteArray(0))
        val bob = NoiseXxHandshake(NoiseRole.Responder, X25519.generate(), ByteArray(0))
        assertEquals(HandshakeStep.Failed(HandshakeFailure.State), bob.writeMessage(X25519.generate()) { ByteArray(0) })

        val alice2 = NoiseXxHandshake(NoiseRole.Initiator, X25519.generate(), ByteArray(0))
        val bob2 = NoiseXxHandshake(NoiseRole.Responder, X25519.generate(), ByteArray(0))
        val m1 = assertIs<HandshakeStep.Write>(alice2.writeMessage(X25519.generate()) { ByteArray(0) })
        assertIs<HandshakeStep.Read>(bob2.readMessage(m1.message))
        val m2 = assertIs<HandshakeStep.Write>(bob2.writeMessage(X25519.generate()) { "payload".encodeToByteArray() })
        val tampered = m2.message.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() }
        assertEquals(HandshakeStep.Failed(HandshakeFailure.Decrypt), alice2.readMessage(tampered))
        assertEquals(HandshakeStep.Failed(HandshakeFailure.Malformed), NoiseXxHandshake(NoiseRole.Responder, X25519.generate(), ByteArray(0)).readMessage(ByteArray(10)))
        assertNull(alice.let { null })
    }

    @Test
    fun aForgedMessageReadOnACopyLeavesTheHandshakeUsable() {
        val alice = NoiseXxHandshake(NoiseRole.Initiator, X25519.generate(), ByteArray(0))
        val bob = NoiseXxHandshake(NoiseRole.Responder, X25519.generate(), ByteArray(0))
        bob.readMessage(assertIs<HandshakeStep.Write>(alice.writeMessage(X25519.generate()) { ByteArray(0) }).message)
        alice.readMessage(assertIs<HandshakeStep.Write>(bob.writeMessage(X25519.generate()) { ByteArray(0) }).message)
        val m3 = assertIs<HandshakeStep.Write>(alice.writeMessage(X25519.generate()) { "payload".encodeToByteArray() })
        // The last byte is in the payload: the static key decrypts first and moves the copy's keys on.
        val forged = m3.message.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte() }

        assertEquals(HandshakeStep.Failed(HandshakeFailure.Decrypt), bob.copy().readMessage(forged))
        val read = assertIs<HandshakeStep.Read>(bob.copy().readMessage(m3.message))
        assertContentEquals(assertNotNull(m3.result).keys.send, assertNotNull(read.result).keys.receive)
        assertIs<HandshakeStep.Read>(bob.readMessage(m3.message), "the original is untouched")
    }

    @Test
    fun transportSurvivesLossAndReorderAndRejectsReplays() {
        val keys = TransportKeys(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        val mirror = TransportKeys(keys.receive, keys.send)
        val sender = TransportCipher(keys)
        val receiver = TransportCipher(mirror)
        val sealed = (0 until 2_000).map { sender.seal(byteArrayOf(it.toByte())) }

        assertIs<OpenResult.Ok>(receiver.open(sealed[5]))
        assertIs<OpenResult.Ok>(receiver.open(sealed[3]), "older, inside the window")
        assertEquals(OpenResult.Replay, receiver.open(sealed[5]))
        assertEquals(OpenResult.Replay, receiver.open(sealed[3]))
        assertIs<OpenResult.Ok>(receiver.open(sealed[1_100]), "a jump ahead")
        assertEquals(OpenResult.Replay, receiver.open(sealed[50]), "older than the window")
        assertIs<OpenResult.Ok>(receiver.open(sealed[1_000]), "inside the window after the jump")
        assertEquals(OpenResult.Replay, receiver.open(sealed[1_000]))
        assertIs<OpenResult.Ok>(receiver.open(sealed[1_999]))
        assertIs<OpenResult.Ok>(receiver.open(sealed[1_100 + 64]), "across a word boundary")
        assertEquals(OpenResult.Replay, receiver.open(sealed[1_100]), "kept after shifting")

        val forged = sealed[1_998].copyOf().also { it[20] = (it[20].toInt() xor 1).toByte() }
        assertEquals(OpenResult.Invalid, receiver.open(forged))
        assertIs<OpenResult.Ok>(receiver.open(sealed[1_998]), "a forged copy does not burn the nonce")
        assertEquals(OpenResult.Invalid, receiver.open(ByteArray(10)))
        assertEquals(2_000L, sender.sealed)
    }

    @Test
    fun fingerprintAndPeerIdFollowAdr018() {
        val fp = Fingerprint.of(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        val expected = Sha256.hash("bitmessage/fp/1".encodeToByteArray() + ByteArray(32) { 1 } + ByteArray(32) { 2 })
        assertContentEquals(expected, fp)
        assertEquals(32, fp.size)
        val shown = Fingerprint.display(fp)
        assertEquals(8, shown.split(" ").size)
        assertEquals(fp.copyOf(2).toHexString().uppercase(), shown.take(4))
        assertEquals(fp.copyOf(8).toHexString(), Fingerprint.peerId(fp).toULong().toString(16).padStart(16, '0'))
    }

    @Test
    fun primitivesMatchRfcVectors() {
        // RFC 7748 §6.1
        val alice = X25519.keyPair("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a".hex())
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", alice.publicKey.toHexString())
        val bobPublic = "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f".hex()
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", X25519.dh(alice.privateKey, bobPublic).toHexString())
        // RFC 8032 §7.1 test 1 (empty message)
        val ed = Ed25519.keyPair("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60".hex())
        assertEquals("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", ed.publicKey.toHexString())
        assertTrue(
            Ed25519.verify(
                ed.publicKey, ByteArray(0),
                ("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                    "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b").hex(),
            ),
        )
        assertTrue(Ed25519.verify(ed.publicKey, "m".encodeToByteArray(), Ed25519.sign(ed.privateKey, "m".encodeToByteArray())))
        assertFalse(Ed25519.verify(ed.publicKey, "n".encodeToByteArray(), Ed25519.sign(ed.privateKey, "m".encodeToByteArray())))
    }
}

internal fun String.hex(): ByteArray = ByteArray(length / 2) { i -> substring(2 * i, 2 * i + 2).toInt(16).toByte() }

internal fun ByteArray.toHexString(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
