package com.yet1other.bit.protocol

import com.yet1other.bit.common.bytes.Decoded
import com.yet1other.bit.mesh.wire.Tlv
import com.yet1other.bit.transport.LinkId

/**
 * LINK_BIND (ADR-013, architecture §5.5, inner payload 0x06): `0x81 linkNonce(16)`, sealed in the session and sent on one direct link. It carries
 * the nonce the sender got in the neighbor's LINK_HELLO on that link. So a fresh random value of the checker comes back to it: the session's peer is
 * at the other end of this very link. A phone that relays every frame, the LINK_HELLOs too, still passes; the check code is the defence there.
 */
internal object LinkBind {
    const val CODE = 0x06
    private const val T_NONCE = 0x81
    private const val NONCE_SIZE = 16

    fun isOne(inner: ByteArray): Boolean = inner.isNotEmpty() && inner[0].toInt() == CODE

    fun encode(nonce: ByteArray): ByteArray {
        require(nonce.size == NONCE_SIZE) { "a nonce of 16 bytes" }
        return byteArrayOf(CODE.toByte()) + Tlv.Writer().put(T_NONCE, nonce).toByteArray()
    }

    /** The nonce, or null when [inner] is malformed. */
    fun decode(inner: ByteArray): ByteArray? {
        if (!isOne(inner)) return null
        val fields = (Tlv.decode(inner.copyOfRange(1, inner.size), mapOf(T_NONCE to NONCE_SIZE)) as? Decoded.Ok)?.value ?: return null
        return fields[T_NONCE]?.takeIf { it.size == NONCE_SIZE }
    }
}

/** A LINK_BIND of ours on its way: again until a hop ack says that the peer opened it. */
internal class BindOnTheWay(val link: LinkId, val epoch: Int) {
    var packets: Set<Long> = emptySet()
    var tries = 0
    var done = false
}
