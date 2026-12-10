package io.github.daneshselwal.cmfcompanion.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** An alarm on the watch. [repeat] bits: Mon=1, Tue=2, Wed=4, Thu=8, Fri=16, Sat=32, Sun=64 (0 = once). */
data class WatchAlarm(val hour: Int, val minute: Int, val enabled: Boolean = true, val repeat: Int = 0)

data class WatchContact(val name: String, val number: String)

/** One day of weather for the watch, in °C. [condition] is a CMF icon code (see [Features.wmoToCmf]). */
data class WeatherDay(val condition: Int, val maxC: Int, val minC: Int, val humidity: Int = 0, val uv: Int = 0, val sunrise: Long = 0, val sunset: Long = 0, val aqi: Int = 0)

data class WeatherNow(
    val location: String,
    val tempC: Int,
    val humidity: Int,
    val windKmh: Int,
    val isDay: Boolean,
    val condition: Int,
    val days: List<WeatherDay>,          // today first
    val hourly: List<Triple<Long, Int, Int>>, // (unix seconds, °C, CMF condition)
    /** US air-quality index now (0 = unknown). */
    val aqi: Int = 0,
)

enum class MusicButton { PLAY, PAUSE, NEXT, PREVIOUS, VOLUME_UP, VOLUME_DOWN }

/**
 * Payloads for the watch's everyday features. Formats come from Gadgetbridge's CMF support
 * (CmfWatchProSupport / CmfPreferences) and, where we have it, from what Nothing X sent our
 * own watch (capture 2026-12-08): notification header byte 02, 27-byte goals, TIME_FORMAT.
 */
object Features {

    /** UTF-8 bytes of [s], cut to at most [max] bytes without splitting a character. */
    fun utf8(s: String?, max: Int): ByteArray {
        val b = (s ?: "").toByteArray(Charsets.UTF_8)
        if (b.size <= max) return b
        var end = max
        while (end > 0 && (b[end].toInt() and 0xC0) == 0x80) end--
        return b.copyOfRange(0, end)
    }

    /** APP_NOTIFICATION: icon, 02, time u32 BE, title length, title (≤20 B), body (≤128 B). */
    fun notification(icon: Int, whenSec: Long, title: String, body: String): ByteArray {
        val t = utf8(title, 20)
        val b = utf8(body, 128)
        return ByteBuffer.allocate(7 + t.size + b.size).order(ByteOrder.BIG_ENDIAN)
            .put(icon.toByte()).put(0x02).putInt(whenSec.toInt()).put(t.size.toByte()).put(t).put(b).array()
    }

    /** Notification icon the watch knows for an Android package (255 = generic). */
    fun iconFor(pkg: String, isCall: Boolean = false): Int = when {
        isCall -> 11
        pkg.startsWith("com.whatsapp.w4b") -> 10
        pkg.startsWith("com.whatsapp") -> 8
        pkg.startsWith("com.snapchat") -> 9
        pkg.startsWith("com.truecaller") -> 11
        pkg.startsWith("org.telegram") || pkg.startsWith("org.thunderdog.challegram") -> 12
        pkg == "com.facebook.orca" -> 13
        pkg.startsWith("com.imo") -> 14
        pkg == "com.facebook.katana" -> 17
        pkg == "com.instagram.android" -> 18
        pkg.startsWith("com.zhiliaoapp.musically") || pkg.startsWith("com.ss.android.ugc") -> 19
        pkg == "jp.naver.line.android" -> 20
        pkg == "com.discord" -> 21
        pkg == "com.google.android.apps.googlevoice" -> 22
        pkg == "com.google.android.gm" -> 27
        pkg.startsWith("com.microsoft.office.outlook") -> 29
        pkg.contains("messaging") || pkg.contains("mms") || pkg.contains("sms") -> 0
        else -> 255
    }

    /** ALARMS_SET: 40 bytes per alarm. Labels are not shown on the watch, so none are sent. */
    fun alarms(list: List<WatchAlarm>): ByteArray {
        val buf = ByteBuffer.allocate(40 * list.size).order(ByteOrder.BIG_ENDIAN)
        list.forEachIndexed { i, a ->
            buf.putInt(a.hour * 3600 + a.minute * 60)
            buf.put(i.toByte()).put((if (a.enabled) 1 else 0).toByte()).put(a.repeat.toByte()).put(0xff.toByte())
            buf.put(ByteArray(24)).put(ByteArray(8))
        }
        return buf.array()
    }

    /** CONTACTS_SET: 32-byte name + 25-byte number per contact. */
    fun contacts(list: List<WatchContact>): ByteArray {
        val buf = ByteBuffer.allocate(57 * list.size)
        for (c in list) {
            val n = utf8(c.name, 32)
            buf.put(n).put(ByteArray(32 - n.size))
            val p = utf8(c.number.filter { it.isDigit() || it == '+' }, 25)
            buf.put(p).put(ByteArray(25 - p.size))
        }
        return buf.array()
    }

    /** MUSIC_INFO_SET: state (0 none, 1 paused, 2 playing), volume, max volume, track[64], artist[64]. */
    fun music(state: Int, volume: Int, maxVolume: Int, track: String?, artist: String?): ByteArray {
        val t = utf8(track, 63)
        val a = utf8(artist, 63)
        return ByteBuffer.allocate(131).put(state.toByte()).put(volume.toByte()).put(maxVolume.toByte())
            .put(t).put(ByteArray(64 - t.size)).put(a).put(ByteArray(64 - a.size)).array()
    }

    fun musicButton(p: ByteArray): MusicButton? {
        if (p.size < 2) return null
        // [action, value], as the watch sends it (seen on the phone 10 Dec): 01 play/pause, 02 track, 03 volume;
        // value 1 = play / next / up, 0 = pause / previous / down.
        return when (((p[0].toInt() and 0xFF) shl 8) or (p[1].toInt() and 0xFF)) {
            0x0100 -> MusicButton.PAUSE
            0x0201 -> MusicButton.NEXT
            0x0200 -> MusicButton.PREVIOUS
            0x0301 -> MusicButton.VOLUME_UP
            0x0300 -> MusicButton.VOLUME_DOWN
            // The older table (bytes the other way round), kept in case some firmware sends it.
            0x0003 -> MusicButton.VOLUME_DOWN
            0x0103 -> MusicButton.VOLUME_UP
            0x0001 -> MusicButton.PAUSE
            0x0101 -> MusicButton.PLAY
            0x0102 -> MusicButton.NEXT
            0x0002 -> MusicButton.PREVIOUS
            else -> null
        }
    }

    /**
     * GOALS_SET, in the 27-byte form Nothing X sent our watch: steps u32 BE, then the rest of
     * Nothing X's bytes unchanged (distance 4000 m, 2000 kcal, and fields we have not decoded).
     */
    fun goals(steps: Int): ByteArray {
        val tail = "00000fa0000007d0000002d00000003c10010101010101"
        val rest = tail.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return ByteBuffer.allocate(4).putInt(steps).array() + rest
    }

    fun unitLength(metric: Boolean) = byteArrayOf(0x01, if (metric) 0 else 1)
    fun unitTemperature(celsius: Boolean) = byteArrayOf(0x01, if (celsius) 0 else 1)
    fun timeFormat(is24h: Boolean) = byteArrayOf(if (is24h) 0 else 1)
    /**
     * GPS_COORDS (ffff/906a), the answer to LOCATION_REQUEST: time (s), longitude, latitude, altitude, each a
     * big-endian 32-bit value; the three coordinates are × 10,000,000 (firmware divides by 1e7).
     * Altitude is wrapped to 32 bits exactly as Nothing X does.
     */
    fun location(epochSeconds: Long, lat: Double, lon: Double, altitudeM: Double): ByteArray =
        ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .putInt(epochSeconds.toInt())
            .putInt((lon * 1e7).toLong().toInt())
            .putInt((lat * 1e7).toLong().toInt())
            .putInt((altitudeM * 1e7).toLong().toInt())
            .array()

    fun wakeOnLift(on: Boolean) = byteArrayOf(if (on) 1 else 0)

    /**
     * USER_PROFILE (group 0x95): height cm, weight kg, age years, 1 = male / 0 = female. The firmware uses
     * it for calories and distance; it replaces out-of-range values with 175 cm / 75 kg / age 20.
     */
    fun profile(heightCm: Int, weightKg: Int, age: Int, male: Boolean) = byteArrayOf(
        heightCm.coerceIn(120, 254).toByte(), weightKg.coerceIn(30, 254).toByte(),
        age.coerceIn(5, 120).toByte(), if (male) 1 else 0,
    )
    fun callReminders(on: Boolean) = byteArrayOf(0x01, if (on) 1 else 0)

    /** STANDING_REMINDER_SET / WATER_REMINDER_SET: on, minutes u16, quiet start/end (seconds of day). */
    fun reminder(on: Boolean, minutes: Int, quietStartMin: Int? = null, quietEndMin: Int? = null): ByteArray {
        val b = ByteBuffer.allocate(11).order(ByteOrder.BIG_ENDIAN).put((if (on) 1 else 0).toByte()).putShort(minutes.coerceIn(0, 180).toShort())
        if (on && quietStartMin != null && quietEndMin != null) b.putInt(quietStartMin * 60).putInt(quietEndMin * 60) else b.putInt(0).putInt(0)
        return b.array()
    }

    /** HEART_MONITORING_ALERTS: off = [00]; else [01, low, high, activeHigh, spo2Low, 0,0,0,0]. */
    fun heartAlerts(low: Int, high: Int, spo2Low: Int): ByteArray =
        if (low == 0 && high == 0 && spo2Low == 0) byteArrayOf(0)
        else byteArrayOf(1, low.toByte(), (if (high != 0) high else 255).toByte(), 255.toByte(), spo2Low.toByte(), 0, 0, 0, 0)

    /** Open-Meteo / WMO weather code to the watch's icon code (night variants for clear / partly cloudy). */
    fun wmoToCmf(code: Int, isDay: Boolean = true): Int {
        val c = when (code) {
            0 -> 1
            1, 2 -> 26
            3 -> 3
            45, 48 -> 6
            51, 53, 55, 61, 63, 65, 80, 81, 82 -> 4
            56, 57, 66, 67 -> 14
            71, 73, 75, 77, 85, 86 -> 11
            95, 96, 99 -> 9
            else -> 0
        }
        return if (isDay) c else when (c) { 1 -> 23; 26 -> 24; 25 -> 22; else -> c }
    }

    /** WEATHER_SET_1 for the Pro 2 (199 bytes, the size Nothing X sends): 7 days, 24 hours, place, sun times. AQI is u16 BE after humidity (Gadgetbridge). */
    fun weather(w: WeatherNow, now: Long): ByteArray {
        val buf = ByteBuffer.allocate(7 * 9 + 24 * 2 + 32 + 7 * 8).order(ByteOrder.BIG_ENDIAN)
        fun t(c: Int) = (c + 100).coerceIn(1, 255).toByte()
        val today = w.days.firstOrNull()
        buf.put(w.condition.toByte()).put(t(w.tempC)).put(t(today?.maxC ?: w.tempC)).put(t(today?.minC ?: w.tempC))
            .put(w.humidity.toByte()).putShort(w.aqi.coerceIn(0, 999).toShort()).put((today?.uv ?: 0).toByte()).put(w.windKmh.coerceIn(0, 255).toByte())
        for (i in 1..6) {
            val d = w.days.getOrNull(i)
            if (d != null) {
                buf.put(d.condition.toByte()).put(t(d.maxC)).put(t(d.maxC)).put(t(d.minC)).put(d.humidity.toByte()).putShort(d.aqi.coerceIn(0, 999).toShort()).put(d.uv.toByte()).put(0)
            } else {
                buf.put(0).put(1).put(1).put(1).put(0).putShort(0).put(0).put(0)
            }
        }
        val nextHour = ((now + 3599) / 3600) * 3600
        val hours = w.hourly.filter { it.first >= nextHour }.take(24)
        hours.forEach { buf.put(t(it.second)).put(it.third.toByte()) }
        repeat(24 - hours.size) { buf.put(1).put(0) }
        val place = utf8(w.location, 30)
        buf.put(place).put(ByteArray(32 - place.size))
        buf.order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 7) {
            val d = w.days.getOrNull(i)
            buf.putInt((d?.sunrise ?: 0).toInt()).putInt((d?.sunset ?: 0).toInt())
        }
        return buf.array()
    }

    // ---------- watch-face files ----------

    data class WatchfaceFile(val name: String, val size: Int) {
        val id: Int get() = dialId(name)
    }

    /** Watch-face id from its name (FNV-1a over UTF-16 units, as FMC / cmf-watch-utils): 10000..0x7FFFFFFE. */
    fun dialId(seed: String): Int {
        var h = 0x811C9DC5L
        for (ch in seed) {
            h = h xor ch.code.toLong()
            h = (h * 0x01000193L) and 0xFFFFFFFFL
        }
        return (10000L + h % (0x7FFFFFFFL - 10000L)).toInt()
    }

    /** Raw CRC32 (reflected 0xEDB88320, init 0, no final XOR), as the watch-face header uses. */
    fun crc32Raw(data: ByteArray, offset: Int, length: Int): Long {
        var crc = 0
        for (i in offset until offset + length) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xEDB88320.toInt() else crc ushr 1 }
        }
        return crc.toLong() and 0xFFFFFFFFL
    }

    /**
     * Check a CMF watch-face file (Gadgetbridge's CmfFwHelper.parseAsWatchface): magic, footer copy
     * of the 36-byte header, lengths and both CRCs. Returns null if it is not a valid watch face, so
     * firmware or random files are never sent.
     */
    fun checkWatchface(f: ByteArray): WatchfaceFile? {
        val h = 36
        if (f.size < h * 2 + 3) return null
        if (f[4] != 1.toByte() || f[5] != 0.toByte() || f[6] != 0.toByte() || (f[7] != 0.toByte() && f[7] != 2.toByte())) return null
        val footer = f.size - h
        for (i in 0 until h) if (f[i] != f[footer + i]) return null
        val nameEnd = (8 until 0x17).firstOrNull { f[it] == 0.toByte() } ?: 0x17
        val name = String(f, 8, nameEnd - 8, Charsets.UTF_8)
        if (name.isEmpty()) return null
        val hb = ByteBuffer.wrap(f, 0, h).order(ByteOrder.LITTLE_ENDIAN)
        val crcHeader = hb.getInt(0x00).toLong() and 0xFFFFFFFFL
        val bodyLen = hb.getInt(0x18).toLong() and 0xFFFFFFFFL
        val resLen = hb.getInt(0x1c).toLong() and 0xFFFFFFFFL
        val crcRes = hb.getInt(0x20).toLong() and 0xFFFFFFFFL
        if (bodyLen != footer.toLong()) return null
        if ((f[h].toInt() and 0xFF) != 0x20) return null
        val treeLen = (f[h + 1].toInt() and 0xFF) or ((f[h + 2].toInt() and 0xFF) shl 8)
        val treeSection = 3 + treeLen
        val resStart = h + treeSection
        if (resStart + resLen != footer.toLong()) return null
        if (crc32Raw(f, 4, (h - 4) + treeSection) != crcHeader) return null
        if (crc32Raw(f, resStart, resLen.toInt()) != crcRes) return null
        return WatchfaceFile(name, f.size)
    }
}

/**
 * 0xA055 installed-dial list the watch sends after auth: [?, ?, count, capacity] then count × u32 LE
 * ids (cmf-watch-utils). Faces added from a phone ("side-loaded") are NOT listed.
 */
data class FaceList(val count: Int, val capacity: Int, val ids: List<Long>) {
    companion object {
        fun parse(p: ByteArray): FaceList? {
            if (p.size < 4) return null
            val count = p[2].toInt() and 0xFF
            val capacity = p[3].toInt() and 0xFF
            val ids = (0 until count).mapNotNull { i ->
                val o = 4 + i * 4
                if (o + 4 > p.size) null
                else (p[o].toLong() and 0xFF) or ((p[o + 1].toLong() and 0xFF) shl 8) or
                    ((p[o + 2].toLong() and 0xFF) shl 16) or ((p[o + 3].toLong() and 0xFF) shl 24)
            }
            return FaceList(count, capacity, ids)
        }
    }
}
