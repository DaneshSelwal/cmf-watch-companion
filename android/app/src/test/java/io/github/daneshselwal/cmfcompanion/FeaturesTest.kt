package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.FaceList
import io.github.daneshselwal.cmfcompanion.protocol.Features
import io.github.daneshselwal.cmfcompanion.protocol.MusicButton
import io.github.daneshselwal.cmfcompanion.protocol.WatchAlarm
import io.github.daneshselwal.cmfcompanion.protocol.WatchContact
import io.github.daneshselwal.cmfcompanion.protocol.WeatherDay
import io.github.daneshselwal.cmfcompanion.protocol.WeatherNow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FeaturesTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test fun goalsMatchNothingXFor10000() {
        assertEquals("0000271000000fa0000007d0000002d00000003c10010101010101", hex(Features.goals(10000)))
    }

    @Test fun notificationLayout() {
        val p = Features.notification(8, 0x01020304, "Mum", "Hi")
        assertEquals("08" + "02" + "01020304" + "03" + hex("Mum".toByteArray()) + hex("Hi".toByteArray()), hex(p))
    }

    @Test fun utf8CutsOnCharacterBoundary() {
        val b = Features.utf8("aé", 2) // é is 2 bytes; must not keep half of it
        assertEquals("a", String(b))
    }

    @Test fun alarmLayout() {
        val p = Features.alarms(listOf(WatchAlarm(7, 30, true, 0x1f), WatchAlarm(9, 0, false, 0)))
        assertEquals(80, p.size)
        assertEquals("00006978" + "00" + "01" + "1f" + "ff", hex(p.copyOfRange(0, 8)))
        assertEquals(1.toByte(), p[44])
    }

    @Test fun contactsAndMusicSizes() {
        assertEquals(114, Features.contacts(listOf(WatchContact("A", "+91 98-76"), WatchContact("B", "1"))).size)
        assertEquals(131, Features.music(2, 5, 15, "Song", "Artist").size)
        assertEquals(MusicButton.NEXT, Features.musicButton(byteArrayOf(1, 2)))
        assertEquals(MusicButton.VOLUME_DOWN, Features.musicButton(byteArrayOf(0, 3)))
        // Codes the watch actually sent on 10 Dec.
        assertEquals(MusicButton.PAUSE, Features.musicButton(byteArrayOf(1, 0)))
        assertEquals(MusicButton.PLAY, Features.musicButton(byteArrayOf(1, 1)))
        assertEquals(MusicButton.NEXT, Features.musicButton(byteArrayOf(2, 1)))
        assertEquals(MusicButton.PREVIOUS, Features.musicButton(byteArrayOf(2, 0)))
        assertEquals(MusicButton.VOLUME_UP, Features.musicButton(byteArrayOf(3, 1)))
        assertEquals(MusicButton.VOLUME_DOWN, Features.musicButton(byteArrayOf(3, 0)))
    }

    @Test fun reminderAndAlerts() {
        assertEquals("01003c0001356000007080", hex(Features.reminder(true, 60, 22 * 60, 8 * 60)))
        assertEquals("00", hex(Features.heartAlerts(0, 0, 0)))
        assertEquals("01" + "28" + "78" + "ff" + "5a" + "00000000", hex(Features.heartAlerts(40, 120, 90)))
    }

    @Test fun weatherIs199Bytes() {
        val w = WeatherNow(
            "Delhi", 31, 40, 10, true, 1,
            List(7) { WeatherDay(1, 33, 22, sunrise = 1_700_000_000L + it * 86400, sunset = 1_700_040_000L + it * 86400) },
            List(48) { Triple(1_700_000_000L + it * 3600, 25, 1) },
        )
        val p = Features.weather(w, 1_700_000_000L)
        assertEquals(199, p.size)
        assertEquals(131.toByte(), p[1]) // 31 °C + 100
        assertEquals("Delhi", String(p, 63 + 48, 5))
        assertEquals(1_700_000_000, ByteBuffer.wrap(p, 63 + 48 + 32, 4).order(ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test fun weatherCarriesAqi() {
        val w = WeatherNow(
            "Delhi", 31, 40, 10, true, 1,
            List(7) { WeatherDay(1, 33, 22, aqi = 150 + it) },
            emptyList(), aqi = 312,
        )
        val p = Features.weather(w, 1_700_000_000L)
        assertEquals(312, ByteBuffer.wrap(p, 5, 2).order(ByteOrder.BIG_ENDIAN).short.toInt())
        assertEquals(151, ByteBuffer.wrap(p, 9 + 5, 2).order(ByteOrder.BIG_ENDIAN).short.toInt()) // day 2
    }

    @Test fun wmoMapping() {
        assertEquals(1, Features.wmoToCmf(0))
        assertEquals(23, Features.wmoToCmf(0, isDay = false))
        assertEquals(9, Features.wmoToCmf(95))
    }

    /** Build a minimal valid watch face the same way the checker reads it. */
    private fun fakeFace(): ByteArray {
        val tree = byteArrayOf(0x20, 4, 0, 9, 9, 9, 9) // 0x20, tree length 4, tree
        val res = ByteArray(10) { it.toByte() }
        val header = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN)
        header.put(4, 1); header.put(5, 0); header.put(6, 0); header.put(7, 0)
        "Face1".toByteArray().forEachIndexed { i, b -> header.put(8 + i, b) }
        val bodyLen = tree.size + res.size
        header.putInt(0x18, 36 + bodyLen)
        header.putInt(0x1c, res.size)
        val h = header.array()
        val file = h + tree + res
        ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).putInt(0x20, Features.crc32Raw(res, 0, res.size).toInt())
        val f2 = h + tree + res
        ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).putInt(0, Features.crc32Raw(f2, 4, 32 + tree.size).toInt())
        return h + tree + res + h
    }

    @Test fun watchfaceCheck() {
        val f = fakeFace()
        assertEquals("Face1", Features.checkWatchface(f)?.name)
        val bad = f.copyOf().also { it[40] = 1 }
        assertNull(Features.checkWatchface(bad))
        assertNull(Features.checkWatchface(ByteArray(500)))
    }

    @Test fun onlyWatchfaceUnblocked() {
        assertTrue(Cmd.DATA_CHUNK_WRITE_FIRMWARE in Cmd.BLOCKED)
        assertTrue(Cmd.DATA_TRANSFER_FIRMWARE_INIT_1_REQUEST in Cmd.BLOCKED)
        assertTrue(Cmd.FACTORY_RESET in Cmd.BLOCKED)
        assertTrue(Cmd.DATA_CHUNK_WRITE_WATCHFACE !in Cmd.BLOCKED)
        assertNotNull(Features.notification(255, 0, "", ""))
    }
}

class WatchfaceIdTest {
    @Test fun dialIdMatchesPythonTool() {
        // values printed by tools/make_watchfaces.py (cmfwatch.watchface.dial_id)
        assertEquals(450857388, Features.dialId("Ember Pixel"))
        assertEquals(359515389, Features.dialId("Arctic"))
        assertEquals(1920449021, Features.dialId("Neon Seg"))
        assertEquals(820821533, Features.dialId("Claude Day"))
    }
}

class PlaintextReplyTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Watch-face INIT_1 reply: plaintext [01], header says 5 (1 + CRC) but the CRC is left out. */
    @Test fun watchfaceInitReplyWithoutCrc() {
        val key = ByteArray(16) { 7 }
        val msg = io.github.daneshselwal.cmfcompanion.protocol.FrameDecoder(key).feed(hex("f50005ffff000100010052") + byteArrayOf(1)).single()
        assertEquals(Cmd.DATA_TRANSFER_WATCHFACE_INIT_1_REPLY, msg.cmd)
        assertEquals(1, msg.payload.size)
        assertEquals(1.toByte(), msg.payload[0])
    }

    /** Same reply with its CRC present: CRC is stripped. */
    @Test fun plaintextReplyWithCrc() {
        val body = byteArrayOf(1)
        val frame = hex("f50005ffff000100010052") + body + io.github.daneshselwal.cmfcompanion.protocol.Frame.crc32le(body)
        val msg = io.github.daneshselwal.cmfcompanion.protocol.FrameDecoder(ByteArray(16)).feed(frame).single()
        assertEquals(1, msg.payload.size)
    }

    @Test
    fun faceListFromHardwareSample() {
        // cmf-watch-utils ble.md sample: header 01 02 03 07, three ids, then CRC.
        val p = "0102030745010000d03f5171dc9c4d3a33490fc2".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val l = FaceList.parse(p)!!
        assertEquals(3, l.count)
        assertEquals(7, l.capacity)
        assertEquals(listOf(325L, 1901150160L, 978164956L), l.ids)
    }
}
