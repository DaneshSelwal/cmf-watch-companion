package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.protocol.Cmd
import io.github.daneshselwal.cmfcompanion.protocol.Extras
import io.github.daneshselwal.cmfcompanion.protocol.Frame
import io.github.daneshselwal.cmfcompanion.protocol.FrameDecoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** Layouts read from the firmware 1.0.0.73 handlers (see docs/WATCH_CAPABILITIES.md). */
class ExtrasTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun switchesAndSleepTarget() {
        assertEquals("0101", hex(Extras.setFlag(true)))
        assertEquals(true, Extras.flagReply(bytes("0101")))
        assertEquals(false, Extras.flagReply(bytes("0100")))
        assertNull(Extras.flagReply(bytes("00")))
        assertEquals("01e001", hex(Extras.sleepTarget(480)))   // 8 h, u16 little-endian
        assertEquals("01f000", hex(Extras.sleepTarget(10)))    // clamped to the watch's 240 min floor
        assertEquals(480, Extras.sleepTargetReply(bytes("01e001")))
        assertEquals("01", hex(Extras.dnd(true)))
        assertTrue(Extras.accepted(bytes("00")))
    }

    @Test fun sportsList() {
        assertEquals("03020301", hex(Extras.sports(listOf(2, 3, 1, 3))))
        assertEquals(listOf(2, 3, 1), Extras.sportsReply(bytes("03020301")))
        assertEquals(36, Extras.sports((1..60).toList()).size - 1)
        assertEquals("Outdoor run", Extras.sportName(0x02))
    }

    @Test fun faceOrder() {
        val p = Extras.faceListSet(1, listOf(325L, 1901150160L))
        assertEquals("0101020045010000d03f5171", hex(p))
    }

    @Test fun cardsRoundTrip() {
        // cycle on, 3 cards: screen 0x0102, widget card with 2 widgets, screen 7
        val reply = bytes("01" + "01" + "03" + "020201" + "01020a010b02" + "020700")
        val c = Extras.cardsReply(reply)!!
        assertTrue(c.cycleScrolling)
        assertEquals(listOf(Extras.Card(2, 0x0102), Extras.Card(1, widgets = listOf(10 to 1, 11 to 2)), Extras.Card(2, 7)), c.cards)
        assertArrayEquals(reply, Extras.cardsSet(c))
    }

    @Test fun worldClock() {
        assertEquals("01020100f000", hex(Extras.worldClockSet(listOf(1, 240, 1))))
        assertEquals(listOf(1, 240), Extras.worldClockReply(bytes("01020100f000")))
        assertEquals("Abu Dhabi", Extras.cityName(1))
        assertEquals("Zagreb", Extras.cityName(126))
        assertEquals("City #116", Extras.cityName(116))   // the message slot, not a city
        assertEquals(125, Extras.CITY_CHOICES.size)
        Extras.CITIES.filter { it.second.isNotEmpty() }.forEach { java.time.ZoneId.of(it.second) }
    }

    @Test fun quickReplies() {
        val d = Extras.quickRepliesData(listOf("OK", " ", "On my way"))
        assertEquals("02" + "01" + "0200" + "4f4b" + "02" + "0900" + hex("On my way".toByteArray()), hex(d))
        assertEquals(listOf("OK", "On my way"), Extras.quickRepliesReply(byteArrayOf(1) + d))
    }

    @Test fun quickReplyEvent() {
        val name = "Mum".toByteArray()
        val p = bytes("01" + "08" + "00") + ByteBuffer.allocate(4).putInt(1765000000).array() + byteArrayOf(name.size.toByte()) + name + "Call you later".toByteArray()
        val r = Extras.quickReplyEvent(p)!!
        assertEquals(8, r.icon)
        assertEquals(1765000000L, r.notificationTime)
        assertEquals("Mum", r.name)
        assertEquals("Call you later", r.text)
    }

    @Test fun todos() {
        val t = Extras.Todo(1, "Buy milk", 1765000000L)
        val d = Extras.todosData(listOf(t))
        val time = hex(ByteBuffer.allocate(4).putInt(1765000000).array())
        assertEquals("01" + "01" + "00" + time + "000000" + "08" + hex("Buy milk".toByteArray()), hex(d))
        assertEquals(listOf(t), Extras.todosReply(byteArrayOf(1) + d))
    }

    @Test fun womenHealth() {
        val p = ByteArray(23).also { it[0] = 1; it[4] = 28 }
        ByteBuffer.wrap(p).putInt(11, 1765000000)
        val w = Extras.womenHealthReply(p)!!
        assertEquals(28, w.bytes[3])
        assertEquals(1765000000L, w.dates[0])
    }

    /** Paged lists: every page starts with the op byte; the decoder keeps it once. */
    @Test fun pagedFramesRoundTrip() {
        val key = ByteArray(16) { it.toByte() }
        val data = Extras.quickRepliesData(List(10) { "Reply number $it with some longer text to fill pages" })
        val frames = Frame.encode(Cmd.QUICK_REPLIES, data, key, pageOp = 1)
        assertTrue(frames.size > 1)
        val dec = FrameDecoder(key)
        // The watch answers a get the same way (op byte 01 on every page), under the _RET code.
        val replyFrames = Frame.encode(Cmd.QUICK_REPLIES_RET, data, key, pageOp = 1)
        val msgs = replyFrames.flatMap { dec.feed(it) }
        assertEquals(1, msgs.size)
        assertArrayEquals(byteArrayOf(1) + data, msgs[0].payload)
        assertEquals(10, Extras.quickRepliesReply(msgs[0].payload)!!.size)
    }
}
