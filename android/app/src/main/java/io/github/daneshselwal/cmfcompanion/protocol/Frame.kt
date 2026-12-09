package io.github.daneshselwal.cmfcompanion.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Frame codec, ported from src/cmfwatch/frame.py (itself a port of Gadgetbridge CmfCharacteristic).
 *
 * F5 | len:u16 | cmd1:u16 | chunkCount:u16 | chunkIndex:u16 | cmd2:u16 | body   (header big-endian)
 * Encrypted body = AES-128-CBC/PKCS7(chunk || crc32le(chunk)), fixed IV.
 */
object Frame {
    const val MAGIC = 0xF5
    const val HEADER_SIZE = 11
    const val DEFAULT_MTU = 247

    private val IV = byteArrayOf(
        0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57,
        0x60, 0x61, 0x62, 0x63, 0x64, 0x65, 0x66, 0x5A,
    )

    class ProtocolException(message: String) : Exception(message)
    class DangerousCommandException(cmd: Cmd) : Exception("${cmd.name} is blocked")

    fun crc32le(data: ByteArray): ByteArray {
        val crc = CRC32().apply { update(data) }.value
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc.toInt()).array()
    }

    fun aesEncrypt(data: ByteArray, key: ByteArray): ByteArray =
        Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(IV))
            doFinal(data)
        }

    fun aesDecrypt(data: ByteArray, key: ByteArray): ByteArray =
        Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(IV))
            doFinal(data)
        }

    fun maxWriteChunk(mtu: Int): Int = minOf(512, maxOf(23, mtu) - 3)

    fun isEncrypted(cmd: Cmd?): Boolean = cmd == null || cmd !in Cmd.PLAINTEXT

    /** Largest page of list data the watch takes in one paged frame (its own pages are 200 bytes). */
    const val PAGE_DATA = 200

    /**
     * Build the GATT writes that carry [payload] for [cmd]. With [pageOp] the payload is list data
     * for a paged command ([Cmd.PAGED]): it is cut into pages of at most [PAGE_DATA] bytes and every
     * page starts with the op byte, as the watch expects (it strips that byte from each page).
     */
    fun encode(cmd: Cmd, payload: ByteArray = ByteArray(0), key: ByteArray? = null, mtu: Int = DEFAULT_MTU, pageOp: Byte? = null): List<ByteArray> {
        if (cmd in Cmd.BLOCKED) throw DangerousCommandException(cmd)
        val writeMax = maxWriteChunk(mtu)
        val bodies: List<ByteArray> = if (isEncrypted(cmd)) {
            if (key == null || key.size != 16) throw ProtocolException("${cmd.name} needs a 16-byte key")
            val maxPlain = ((writeMax - HEADER_SIZE) / 16) * 16 - 4 - 1
            if (maxPlain < 1) throw ProtocolException("MTU $mtu too small for an encrypted frame")
            if (pageOp != null) {
                val pages = if (payload.isEmpty()) listOf(ByteArray(0)) else split(payload, minOf(PAGE_DATA, maxPlain - 1))
                pages.map { byteArrayOf(pageOp) + it }.map { aesEncrypt(it + crc32le(it), key) }
            } else if (payload.isEmpty()) {
                listOf(ByteArray(0))
            } else {
                split(payload, maxPlain).map { aesEncrypt(it + crc32le(it), key) }
            }
        } else {
            val maxPlain = writeMax - HEADER_SIZE - 4 - 2
            if (payload.isEmpty()) listOf(ByteArray(0)) else split(payload, maxPlain).map { it + crc32le(it) }
        }
        return bodies.mapIndexed { i, body ->
            ByteBuffer.allocate(HEADER_SIZE + body.size).order(ByteOrder.BIG_ENDIAN).apply {
                put(MAGIC.toByte())
                putShort(body.size.toShort())
                putShort(cmd.cmd1.toShort())
                putShort(bodies.size.toShort())
                putShort((i + 1).toShort())
                putShort(cmd.cmd2.toShort())
                put(body)
            }.array()
        }
    }

    private fun split(data: ByteArray, size: Int): List<ByteArray> =
        (data.indices step size).map { data.copyOfRange(it, minOf(it + size, data.size)) }
}

data class Message(val cmd: Cmd?, val cmd1: Int, val cmd2: Int, val payload: ByteArray) {
    val name: String get() = cmd?.name ?: "UNKNOWN %04x/%04x".format(cmd1, cmd2)
}

/** Reassembles notifications from one characteristic into whole messages. */
class FrameDecoder(var key: ByteArray? = null, private val log: (String) -> Unit = {}) {
    private val buf = ByteArrayOutputStream()
    private val chunks = HashMap<Int, Pair<Int, ByteArrayOutputStream>>()
    private var lastEncrypted = false

    fun feed(data: ByteArray): List<Message> {
        buf.write(data)
        val out = mutableListOf<Message>()
        while (buf.size() > 0) {
            val bytes = buf.toByteArray()
            if ((bytes[0].toInt() and 0xFF) != Frame.MAGIC) {
                log("bad frame start, dropping ${bytes.size} bytes")
                buf.reset()
                break
            }
            if (bytes.size < Frame.HEADER_SIZE) break
            val hb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            hb.get()
            val length = hb.short.toInt() and 0xFFFF
            val cmd1 = hb.short.toInt() and 0xFFFF
            val count = hb.short.toInt() and 0xFFFF
            val index = hb.short.toInt() and 0xFFFF
            val cmd2 = hb.short.toInt() and 0xFFFF
            // Encrypted bodies are whole AES blocks. Anything else is plaintext, and the Pro 2's
            // plaintext frames (pair reply, watch-face replies) declare len = payload + 4 but omit
            // the CRC (cmf-watch-utils, verified on hardware).
            val encrypted = length > 0 && length % 16 == 0 && Cmd.fromCodes(cmd1, cmd2) !in Cmd.PLAINTEXT
            var bodyLen = length
            if (bytes.size < Frame.HEADER_SIZE + length) {
                if (!encrypted && length >= 4 && bytes.size >= Frame.HEADER_SIZE + length - 4) bodyLen = length - 4 else break
            }
            val end = Frame.HEADER_SIZE + bodyLen
            val body = bytes.copyOfRange(Frame.HEADER_SIZE, end)
            buf.reset()
            buf.write(bytes, end, bytes.size - end)
            lastEncrypted = encrypted
            frame(cmd1, cmd2, count, index, body)?.let(out::add)
        }
        return out
    }

    private fun frame(cmd1: Int, cmd2: Int, count: Int, index: Int, body: ByteArray): Message? {
        val cmd = Cmd.fromCodes(cmd1, cmd2)
        val codes = (cmd1 shl 16) or cmd2
        val chunk: ByteArray = when {
            body.isEmpty() -> body
            lastEncrypted -> {
                val k = key ?: return null.also { log("encrypted frame but no key") }
                val plain = try {
                    Frame.aesDecrypt(body, k)
                } catch (e: Exception) {
                    chunks.remove(codes)
                    // AUTH_FAILED comes in plaintext (Pro 2 sends ASCII "restar").
                    return if (cmd == Cmd.AUTH_FAILED) Message(cmd, cmd1, cmd2, body) else null
                }
                val c = plain.copyOfRange(0, plain.size - 4)
                if (!Frame.crc32le(c).contentEquals(plain.copyOfRange(plain.size - 4, plain.size))) {
                    log("CRC mismatch for ${cmd?.name}")
                    chunks.remove(codes)
                    return null
                }
                c
            }
            // Plaintext: drop a trailing CRC32 if one is there.
            body.size >= 4 && Frame.crc32le(body.copyOfRange(0, body.size - 4)).contentEquals(body.copyOfRange(body.size - 4, body.size)) ->
                body.copyOfRange(0, body.size - 4)
            else -> body
        }
        if (count <= 1) return Message(cmd, cmd1, cmd2, chunk)
        // Paged lists repeat the op byte at the start of every page: keep it only once.
        val part = if (cmd in Cmd.PAGED && index > 1 && chunk.isNotEmpty()) chunk.copyOfRange(1, chunk.size) else chunk

        var (expected, acc) = chunks[codes] ?: (1 to ByteArrayOutputStream())
        if (index != expected) {
            if (index != 1) return null
            acc = ByteArrayOutputStream()
        }
        acc.write(part)
        if (index < count) {
            chunks[codes] = (index + 1) to acc
            return null
        }
        chunks.remove(codes)
        return Message(cmd, cmd1, cmd2, acc.toByteArray())
    }
}
