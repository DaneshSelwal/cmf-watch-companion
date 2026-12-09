package io.github.daneshselwal.cmfcompanion.protocol

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom

/** Key maths, ported from src/cmfwatch/auth.py. See PROTOCOL.md for the flow. */
object Auth {
    const val A5: Byte = 0xA5.toByte()

    class AuthException(message: String) : Exception(message)

    fun sha256(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run {
            parts.forEach { update(it) }
            digest()
        }

    fun phoneNamePayload(name: String): ByteArray = byteArrayOf(A5) + name.toByteArray(Charsets.UTF_8)

    fun sessionKey(nonce: ByteArray, k1: ByteArray): ByteArray = sha256(nonce, k1).copyOfRange(0, 16)

    /** Shell command that makes the watch reveal its pairing secret S. */
    val GETSECRET_REQUEST: ByteArray = "AT GETSECRET".toByteArray(Charsets.US_ASCII)

    /** Parse the shell reply "GETSECRET:<32 hex>,OK" into the 16-byte secret S. */
    fun parseGetSecret(reply: ByteArray): ByteArray {
        val text = String(reply, Charsets.US_ASCII).trim()
        if (!text.startsWith("GETSECRET:")) throw AuthException("unexpected shell reply (${reply.size} B)")
        if (!text.endsWith(",OK")) throw AuthException("watch refused GETSECRET")
        val hex = text.substring(10, minOf(42, text.length))
        if (!Regex("[0-9a-fA-F]{32}").matches(hex)) throw AuthException("bad GETSECRET reply")
        return hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    /** AUTH_PAIR_REQUEST payload = R1 || SHA256(R1 || S). Returns R1 and the payload. */
    fun pairRequest(secret: ByteArray, r1: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }): Pair<ByteArray, ByteArray> =
        r1 to (r1 + sha256(r1, secret))

    /**
     * TIME payload: big-endian unix seconds + UTC offset in ms, zero-padded to 20 bytes
     * exactly as Nothing X sends it (Gadgetbridge sends the first 8 bytes only).
     */
    fun timePayload(unixSeconds: Long, utcOffsetMs: Int): ByteArray =
        ByteBuffer.allocate(20).putInt(unixSeconds.toInt()).putInt(utcOffsetMs).array()

    fun pairReplyToK1(payload: ByteArray, r1: ByteArray, secret: ByteArray): ByteArray {
        if (payload.size < 48) throw AuthException("pair reply too short")
        val r2 = payload.copyOfRange(0, 16)
        val signed = payload.copyOfRange(16, 48)
        if (!MessageDigest.isEqual(signed, sha256(r2, secret))) throw AuthException("random2 signature mismatch")
        return sha256(r1, r2, secret).copyOfRange(0, 16)
    }

    /** Parse a 16-byte key written as hex (accepts 0x, spaces, colons). */
    fun parseKey(text: String): ByteArray {
        val t = text.trim().removePrefix("0x").removePrefix("0X").replace(Regex("[\\s:-]"), "")
        if (!Regex("[0-9a-fA-F]{32}").matches(t)) throw AuthException("key must be 32 hex characters")
        return t.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    /** Short, non-secret identifier for a key (first 8 hex of its SHA-256). */
    fun fingerprint(key: ByteArray): String = sha256(key).take(4).joinToString("") { "%02x".format(it) }
}
