package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.protocol.Auth
import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.Frame
import io.github.daneshselwal.cmfcompanion.protocol.FrameDecoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Byte-exact vectors produced by the Python library (src/cmfwatch), which is verified
 * against the real watch and against OpenSSL. If these fail, the Kotlin port drifted.
 */
class ProtocolVectorsTest {
    private val key = hex("00112233445566778899aabbccddeeff")

    @Test fun phoneNameFrame() = assertEquals(
        "f50010ffff0001000180494cb0ba4ae8efa6764374a06655bcf76f",
        Frame.encode(Cmd.AUTH_PHONE_NAME, Auth.phoneNamePayload("Test"), key).single().toHex(),
    )

    @Test fun firmwareGetFrame() = assertEquals(
        "f50010ffff00010001800603fbe3d875a633318e45d6ef391b1afe",
        Frame.encode(Cmd.FIRMWARE_VERSION_GET, byteArrayOf(Auth.A5), key).single().toHex(),
    )

    @Test fun emptyFrame() = assertEquals(
        "f50000ffff000100018006",
        Frame.encode(Cmd.FIRMWARE_VERSION_GET, ByteArray(0), key).single().toHex(),
    )

    @Test fun plaintextPairRequest() = assertEquals(
        "f50034ffff000100018047" + (0 until 48).joinToString("") { "%02x".format(it) } + "71212005",
        Frame.encode(Cmd.AUTH_PAIR_REQUEST, ByteArray(48) { it.toByte() }).single().toHex(),
    )

    @Test fun multiChunkFramesMatchPython() {
        val payload = ByteArray(512) { (it % 256).toByte() }
        val frames = Frame.encode(Cmd.ACTIVITY_DATA, payload, key, mtu = 100)
        assertEquals(7, frames.size)
        assertEquals(
            "f500500056000700010001c988d146dc0eb74752b90ab2b5425d1d903719357c84d670879a025520844c251eef8073ffb4ab2a6489d945556f2d9036609d8ce3b5479a5b24166b29a3778ee678aefea3831e5a7e80443099ace4ba",
            frames.first().toHex(),
        )
        assertEquals(
            "f5005000560007000700017858d60b71117e756d504e0a4fdafc0e5cffaa0aaf17e45b92daedc9b6e69509fa0aac84c78313b154e7492618352d828f89cbd8aa319d65889d4a8a9a97a544cbcad9349a6b24f5dad16a4b9a9ba033",
            frames.last().toHex(),
        )
        val decoder = FrameDecoder(key)
        val msgs = frames.flatMap { decoder.feed(it) }
        assertEquals(1, msgs.size)
        assertArrayEquals(payload, msgs.single().payload)
    }

    @Test fun sessionKey() = assertEquals(
        "7c60c2eeca5daa6292fe4992e4ced9ae",
        Auth.sessionKey(ByteArray(16) { 0xAA.toByte() }, key).toHex(),
    )

    @Test fun k1FromPairReply() {
        val secret = ByteArray(16) { it.toByte() }
        val r2 = ByteArray(16)
        val reply = r2 + Auth.sha256(r2, secret)
        assertEquals("da4bb85bb4d7329cf8739975691e3de0", Auth.pairReplyToK1(reply, ByteArray(16) { 1 }, secret).toHex())
    }

    @Test fun overstatedLengthQuirk() {
        val payload = ByteArray(48) { it.toByte() }
        val frame = hex("f50034ffff000100010048") + payload
        val msg = FrameDecoder().feed(frame).single()
        assertEquals(Cmd.AUTH_PAIR_REPLY, msg.cmd)
        assertArrayEquals(payload, msg.payload)
    }

    @Test fun splitNotifications() {
        val frame = Frame.encode(Cmd.STRESS, ByteArray(100) { it.toByte() }, key).single()
        val d = FrameDecoder(key)
        assertEquals(0, d.feed(frame.copyOfRange(0, 5)).size)
        assertEquals(1, d.feed(frame.copyOfRange(5, frame.size)).size)
    }

    @Test fun authFailedPlaintextBody() {
        val frame = hex("f50006ffff00010001a061726573746172")
        val msg = FrameDecoder(key).feed(frame).single()
        assertEquals(Cmd.AUTH_FAILED, msg.cmd)
        assertEquals("restar", String(msg.payload))
    }

    @Test fun dangerousCommandsBlocked() {
        for (cmd in Cmd.BLOCKED) {
            assertThrows(Frame.DangerousCommandException::class.java) { Frame.encode(cmd, byteArrayOf(1), key) }
        }
        assert(Cmd.FACTORY_RESET in Cmd.BLOCKED)
    }

    @Test fun parseKeyAndFingerprint() {
        assertArrayEquals(key, Auth.parseKey("0x00112233445566778899AABBCCDDEEFF\n"))
        assertEquals(8, Auth.fingerprint(key).length)
    }

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
