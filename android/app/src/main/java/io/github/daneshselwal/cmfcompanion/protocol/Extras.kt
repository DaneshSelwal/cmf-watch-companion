package io.github.daneshselwal.cmfcompanion.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The watch's "hidden" features: payloads read straight out of firmware 1.0.0.73 (app_073.bin,
 * command handlers in the 0xffff/90xx range and the ability groups 0x99 / 0xdc). Everything here
 * was decoded from the handler code; see docs/WATCH_CAPABILITIES.md. Where a byte's meaning is
 * not known, it is kept as read from the watch and sent back unchanged.
 *
 * Common pattern for the 90xx switches: [00] = get, answered with [01, value…];
 * [01, value…] = set, answered with [00].
 */
object Extras {
    val GET = byteArrayOf(0)

    fun u16le(p: ByteArray, o: Int) = (p[o].toInt() and 0xFF) or ((p[o + 1].toInt() and 0xFF) shl 8)
    private fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())

    /** True when a set was accepted ([00]). */
    fun accepted(p: ByteArray) = p.firstOrNull() == 0.toByte()

    // ---------------- on / off switches: vitality (9070), workout detection (907a) ----------------

    fun setFlag(on: Boolean) = byteArrayOf(1, if (on) 1 else 0)
    fun flagReply(p: ByteArray): Boolean? = if (p.size >= 2 && p[0] == 1.toByte()) p[1] != 0.toByte() else null

    // ---------------- do not disturb (ability 0x99) ----------------

    /** DO_NOT_DISTURB set payload; the watch takes only 0 or 1. */
    fun dnd(on: Boolean) = byteArrayOf(if (on) 1 else 0)
    fun dndReply(p: ByteArray): Boolean? = p.firstOrNull()?.let { it != 0.toByte() }

    // ---------------- sleep target (9074) ----------------

    const val SLEEP_MIN = 240
    const val SLEEP_MAX = 1440

    /** Minutes of sleep the watch aims for; it refuses values outside 240..1440. */
    fun sleepTarget(minutes: Int) = byteArrayOf(1) + le16(minutes.coerceIn(SLEEP_MIN, SLEEP_MAX))
    fun sleepTargetReply(p: ByteArray): Int? = if (p.size >= 3 && p[0] == 1.toByte()) u16le(p, 1) else null

    // ---------------- workout list (ability 0xdc) ----------------

    const val MAX_SPORTS = 36

    /** SPORTS_SET: [count, codes…], at most 36 (what Gadgetbridge and the firmware allow). */
    fun sports(codes: List<Int>): ByteArray {
        val c = codes.distinct().take(MAX_SPORTS)
        return byteArrayOf(c.size.toByte()) + ByteArray(c.size) { c[it].toByte() }
    }

    fun sportsReply(p: ByteArray): List<Int>? {
        if (p.isEmpty()) return null
        val n = (p[0].toInt() and 0xFF).coerceAtMost(p.size - 1)
        return (1..n).map { p[it].toInt() and 0xFF }
    }

    /** Workout types (code → name), from Gadgetbridge's CmfActivityType. */
    val SPORTS: List<Pair<Int, String>> = listOf(
        0x01 to "Outdoor walk", 0x02 to "Outdoor run", 0x03 to "Indoor run", 0x19 to "Indoor walk",
        0x05 to "Outdoor cycling", 0x72 to "Indoor cycling", 0x04 to "Mountain hike", 0x1A to "Hiking",
        0x18 to "Cross trainer", 0x10 to "Free training", 0x13 to "Strength training", 0x0F to "Yoga",
        0x21 to "Boxing", 0x0E to "Rower", 0x0D to "Dynamic cycle", 0x73 to "Stair stepper",
        0x26 to "Treadmill", 0x35 to "Kickboxing", 0x5C to "HIIT", 0x4E to "Fitness exercises",
        0x06 to "Jump rope", 0x2C to "Pilates", 0x74 to "CrossFit", 0x2E to "Functional training",
        0x2F to "Physical training", 0x25 to "Taekwondo", 0x50 to "Tae Bo", 0x1B to "Cross-country run",
        0x29 to "Karate", 0x54 to "Fencing", 0x4B to "Core training", 0x75 to "Kendo",
        0x56 to "Horizontal bar", 0x57 to "Parallel bars", 0x92 to "Cool-down", 0x2B to "Cross training",
        0x11 to "Sit-ups", 0x4D to "Fitness gaming", 0x94 to "Aerobics", 0x95 to "Rolling",
        0x31 to "Flexibility", 0x23 to "Gymnastics", 0x27 to "Track and field", 0x67 to "Push-ups",
        0x99 to "Battle rope", 0x9A to "Smith machine", 0x66 to "Pull-ups", 0x68 to "Plank",
        0x9E to "Javelin", 0x6C to "Long jump", 0x6A to "High jump", 0x5F to "Trampoline",
        0x9F to "Dumbbells", 0x76 to "Belly dance", 0x77 to "Jazz dance", 0x33 to "Latin dance",
        0x36 to "Ballet", 0x34 to "Street dance", 0x9B to "Zumba", 0x78 to "Other dance",
        0x58 to "Roller skating", 0x38 to "Martial arts", 0x1F to "Tai chi", 0x59 to "Hula hoop",
        0x43 to "Disc sports", 0x5A to "Darts", 0x30 to "Archery", 0x1D to "Horse riding",
        0x70 to "Kite flying", 0x71 to "Swing", 0x15 to "Stairs", 0x42 to "Fishing",
        0x96 to "Hand cycling", 0x97 to "Mind and body", 0x53 to "Wrestling", 0x9C to "Kabaddi",
        0xA0 to "Karting", 0x09 to "Badminton", 0x0A to "Table tennis", 0x0C to "Tennis",
        0x7C to "Billiards", 0x3B to "Bowling", 0x49 to "Volleyball", 0x20 to "Shuttlecock",
        0x39 to "Handball", 0x3A to "Baseball", 0x55 to "Softball", 0x0B to "Cricket",
        0x44 to "Rugby", 0x1E to "Hockey", 0x3C to "Squash", 0x81 to "Dodgeball",
        0x07 to "Football", 0x08 to "Basketball", 0x37 to "Australian football", 0x45 to "Golf",
        0x5B to "Pickleball", 0x98 to "Lacrosse", 0x9D to "Shot put", 0x7D to "Beach football",
        0x7E to "Beach volleyball", 0x7F to "Gateball", 0x80 to "Sepak takraw", 0x82 to "Sailing",
        0x64 to "Surfing", 0x87 to "Jet ski", 0x4C to "Skating", 0x24 to "Ice hockey",
        0x3D to "Curling", 0x3E to "Snowboarding", 0x6E to "Cross-country skiing", 0x48 to "Snow sports",
        0x22 to "Skiing", 0x8A to "Luge", 0x60 to "Skateboarding", 0x69 to "Rock climbing",
        0x93 to "Hunting", 0x8E to "Parachuting", 0x8F to "Auto racing", 0x62 to "Parkour",
    )

    fun sportName(code: Int) = SPORTS.firstOrNull { it.first == code }?.second ?: "Workout #$code"

    // ---------------- face order (9055) ----------------

    /**
     * FACE_LIST_SET: [01, index of the face to show, count, 00, ids u32 LE…], at most 10 faces.
     * The app only ever sends the watch's own list in a new order (never fewer faces), because
     * the firmware tidies up files of faces that drop out of the list.
     */
    fun faceListSet(currentIndex: Int, ids: List<Long>): ByteArray {
        val list = ids.take(10)
        val b = ByteBuffer.allocate(4 + 4 * list.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(1).put(currentIndex.coerceIn(0, maxOf(0, list.size - 1)).toByte()).put(list.size.toByte()).put(0)
        list.forEach { b.putInt(it.toInt()) }
        return b.array()
    }

    // ---------------- cards / widgets order (906d) ----------------

    /**
     * One card in the watch's swipe-left list. [type] 2 = a full screen ([viewId]); type 1 = a widget
     * card holding up to 4 widgets as (widget id, parameter) pairs.
     */
    data class Card(val type: Int, val viewId: Int = 0, val widgets: List<Pair<Int, Int>> = emptyList())
    data class Cards(val cycleScrolling: Boolean, val cards: List<Card>)

    fun cardsReply(p: ByteArray): Cards? {
        if (p.size < 3 || p[0] != 1.toByte()) return null
        val n = p[2].toInt() and 0xFF
        val out = mutableListOf<Card>()
        var o = 3
        repeat(n) {
            if (o >= p.size) return@repeat
            when (p[o].toInt() and 0xFF) {
                2 -> { if (o + 3 > p.size) return null; out += Card(2, u16le(p, o + 1)); o += 3 }
                1 -> {
                    val cnt = (p.getOrNull(o + 1)?.toInt() ?: 0) and 0xFF
                    if (o + 2 + cnt * 2 > p.size) return null
                    out += Card(1, widgets = (0 until cnt).map { (p[o + 2 + it * 2].toInt() and 0xFF) to (p[o + 3 + it * 2].toInt() and 0xFF) })
                    o += 2 + cnt * 2
                }
                else -> return null
            }
        }
        return Cards(p[1] != 0.toByte(), out)
    }

    fun cardsSet(c: Cards): ByteArray {
        val list = c.cards.take(8)
        val b = java.io.ByteArrayOutputStream()
        b.write(1); b.write(if (c.cycleScrolling) 1 else 0); b.write(list.size)
        for (card in list) {
            if (card.type == 2) { b.write(2); b.write(le16(card.viewId)) }
            else {
                val w = card.widgets.take(4)
                b.write(1); b.write(w.size); w.forEach { (id, param) -> b.write(id); b.write(param) }
            }
        }
        return b.toByteArray()
    }

    // ---------------- world clock (906f) ----------------

    const val MAX_CITIES = 20

    fun worldClockReply(p: ByteArray): List<Int>? {
        if (p.size < 2 || p[0] != 1.toByte()) return null
        val n = (p[1].toInt() and 0xFF).coerceAtMost((p.size - 2) / 2)
        return (0 until n).map { u16le(p, 2 + it * 2) }
    }

    fun worldClockSet(ids: List<Int>): ByteArray {
        val l = ids.distinct().take(MAX_CITIES)
        return byteArrayOf(1, l.size.toByte()) + l.flatMap { le16(it).toList() }.toByteArray()
    }

    /**
     * The watch's city list in its own order (firmware text table, strings 653–778). City id = position
     * + 1, our reading of the firmware (the watch skips id 0); slot 116 holds a message, not a city.
     * The Java zone is only for showing local time in the app; the watch keeps its own offsets.
     */
    val CITIES: List<Pair<String, String>> = listOf(
        "Abu Dhabi" to "Asia/Dubai", "Addis Ababa" to "Africa/Addis_Ababa", "Adelaide" to "Australia/Adelaide", "Aden" to "Asia/Aden",
        "Alaska" to "America/Anchorage", "Algiers" to "Africa/Algiers", "Alma-Ata" to "Asia/Almaty", "Amman" to "Asia/Amman",
        "Amsterdam" to "Europe/Amsterdam", "San Juan" to "America/Puerto_Rico", "Ankara" to "Europe/Istanbul", "Antananarivo" to "Indian/Antananarivo",
        "Asunción" to "America/Asuncion", "Athens" to "Europe/Athens", "Atlanta" to "America/New_York", "Auckland" to "Pacific/Auckland",
        "Baghdad" to "Asia/Baghdad", "Bangkok" to "Asia/Bangkok", "Beijing" to "Asia/Shanghai", "Beirut" to "Asia/Beirut",
        "Berlin" to "Europe/Berlin", "Brasilia" to "America/Sao_Paulo", "Brisbane" to "Australia/Brisbane", "Brussels" to "Europe/Brussels",
        "Bucharest" to "Europe/Bucharest", "Budapest" to "Europe/Budapest", "Buenos Aires" to "America/Argentina/Buenos_Aires", "Cairo" to "Africa/Cairo",
        "Cape Town" to "Africa/Johannesburg", "Caracas" to "America/Caracas", "Casablanca" to "Africa/Casablanca", "Chicago" to "America/Chicago",
        "Chita" to "Asia/Chita", "Copenhagen" to "Europe/Copenhagen", "Darwin" to "Australia/Darwin", "Dhaka" to "Asia/Dhaka",
        "Jakarta" to "Asia/Jakarta", "Dubai" to "Asia/Dubai", "Dublin" to "Europe/Dublin", "Edmonton" to "America/Edmonton",
        "Frankfurt" to "Europe/Berlin", "Geneva" to "Europe/Zurich", "Guatemala" to "America/Guatemala", "Hanoi" to "Asia/Ho_Chi_Minh",
        "Harare" to "Africa/Harare", "Havana" to "America/Havana", "Helsinki" to "Europe/Helsinki", "Hong Kong" to "Asia/Hong_Kong",
        "Honolulu" to "Pacific/Honolulu", "Irkutsk" to "Asia/Irkutsk", "Islamabad" to "Asia/Karachi", "Istanbul" to "Europe/Istanbul",
        "Jerusalem" to "Asia/Jerusalem", "Kabul" to "Asia/Kabul", "Kaliningrad" to "Europe/Kaliningrad", "Kamchatka" to "Asia/Kamchatka",
        "Karachi" to "Asia/Karachi", "Kathmandu" to "Asia/Kathmandu", "Khartoum" to "Africa/Khartoum", "Kiev" to "Europe/Kiev",
        "Kingston" to "America/Jamaica", "Kiritimati" to "Pacific/Kiritimati", "Kuala Lumpur" to "Asia/Kuala_Lumpur", "Kuwait" to "Asia/Kuwait",
        "La Paz" to "America/La_Paz", "Lagos" to "Africa/Lagos", "Lima" to "America/Lima", "Lisbon" to "Europe/Lisbon",
        "London" to "Europe/London", "Los Angeles" to "America/Los_Angeles", "Madrid" to "Europe/Madrid", "Magadan" to "Asia/Magadan",
        "Managua" to "America/Managua", "Manila" to "Asia/Manila", "Mexico City" to "America/Mexico_City", "Minsk" to "Europe/Minsk",
        "Monterrey" to "America/Monterrey", "Montevideo" to "America/Montevideo", "Moscow" to "Europe/Moscow", "Mumbai" to "Asia/Kolkata",
        "Muscat" to "Asia/Muscat", "Nairobi" to "Africa/Nairobi", "Nassau" to "America/Nassau", "New Delhi" to "Asia/Kolkata",
        "New York" to "America/New_York", "Novosibirsk" to "Asia/Novosibirsk", "Oslo" to "Europe/Oslo", "Paris" to "Europe/Paris",
        "Perth" to "Australia/Perth", "Phnom Penh" to "Asia/Phnom_Penh", "Phoenix" to "America/Phoenix", "Prague" to "Europe/Prague",
        "Praia" to "Atlantic/Cape_Verde", "Pyongyang" to "Asia/Pyongyang", "Reykjavík" to "Atlantic/Reykjavik", "Rio de Janeiro" to "America/Sao_Paulo",
        "Riyadh" to "Asia/Riyadh", "Rome" to "Europe/Rome", "Saint Petersburg" to "Europe/Moscow", "Samara" to "Europe/Samara",
        "San Francisco" to "America/Los_Angeles", "San Salvador" to "America/El_Salvador", "Santiago" to "America/Santiago", "Seoul" to "Asia/Seoul",
        "Singapore" to "Asia/Singapore", "Sofia" to "Europe/Sofia", "Stockholm" to "Europe/Stockholm", "Suva" to "Pacific/Fiji",
        "Sydney" to "Australia/Sydney", "Taiwan, China" to "Asia/Taipei", "Tallinn" to "Europe/Tallinn", "Tegucigalpa" to "America/Tegucigalpa",
        "Tehran" to "Asia/Tehran", "Tokyo" to "Asia/Tokyo", "Toronto" to "America/Toronto", "" to "",
        "Vancouver" to "America/Vancouver", "Vienna" to "Europe/Vienna", "Vladivostok" to "Asia/Vladivostok", "Warsaw" to "Europe/Warsaw",
        "Washington" to "America/New_York", "Wellington" to "Pacific/Auckland", "Windhoek" to "Africa/Windhoek", "Winnipeg" to "America/Winnipeg",
        "Yangon" to "Asia/Yangon", "Zagreb" to "Europe/Zagreb",
    )

    fun cityName(id: Int): String = CITIES.getOrNull(id - 1)?.first?.ifEmpty { null } ?: "City #$id"
    fun cityZone(id: Int): String? = CITIES.getOrNull(id - 1)?.second?.ifEmpty { null }

    /** (id, name) of every real city, alphabetical. */
    val CITY_CHOICES: List<Pair<Int, String>> get() =
        CITIES.mapIndexedNotNull { i, (n, _) -> if (n.isEmpty()) null else (i + 1) to n }.sortedBy { it.second }

    // ---------------- quick replies (9073, paged) ----------------

    const val MAX_REPLIES = 10
    const val MAX_REPLY_BYTES = 420

    /** List data (without the op byte): [count, then per reply: index (1-based), length u16 LE, UTF-8 text]. */
    fun quickRepliesData(replies: List<String>): ByteArray {
        val b = java.io.ByteArrayOutputStream()
        val list = replies.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_REPLIES)
        b.write(list.size)
        list.forEachIndexed { i, r ->
            val t = Features.utf8(r, MAX_REPLY_BYTES)
            b.write(i + 1); b.write(le16(t.size)); b.write(t)
        }
        return b.toByteArray()
    }

    /** Reply to a get, op byte included: [01, count, items…]. */
    fun quickRepliesReply(p: ByteArray): List<String>? {
        if (p.size < 2 || p[0] != 1.toByte()) return null
        val n = p[1].toInt() and 0xFF
        val out = mutableListOf<String>()
        var o = 2
        repeat(n) {
            if (o + 3 > p.size) return out
            val len = u16le(p, o + 1)
            if (o + 3 + len > p.size) return out
            out += String(p, o + 3, len, Charsets.UTF_8)
            o += 3 + len
        }
        return out
    }

    /**
     * What the watch sends when you pick a quick reply on a notification (QUICK_REPLY_EVENT):
     * [01, app icon, page flag, notification time u32 BE, name length, name, reply text]. The time is
     * the one we put in the notification, so it identifies which notification was answered.
     * Long replies come in several pages, each repeating the header.
     */
    data class QuickReply(val icon: Int, val notificationTime: Long, val name: String, val text: String)

    fun quickReplyEvent(p: ByteArray): QuickReply? {
        if (p.size < 8 || p[0] != 1.toByte()) return null
        val nameLen = p[7].toInt() and 0xFF
        val header = 8 + nameLen
        if (p.size < header) return null
        val name = String(p, 8, nameLen, Charsets.UTF_8)
        val page = header + (200 - nameLen)
        val text = java.io.ByteArrayOutputStream()
        var o = 0
        while (o < p.size) {
            val end = minOf(p.size, o + page)
            if (o + header <= end) text.write(p, o + header, end - o - header)
            o = end
        }
        val time = ByteBuffer.wrap(p, 3, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
        return QuickReply(p[1].toInt() and 0xFF, time, name, String(text.toByteArray(), Charsets.UTF_8).trimEnd('\u0000'))
    }

    fun quickReplyResult(sent: Boolean) = byteArrayOf(if (sent) 0 else 1)

    // ---------------- to-do list (9072, paged) ----------------

    const val MAX_TODOS = 40
    const val MAX_TODO_BYTES = 150

    /**
     * One to-do. Record on the wire: [id, flag1, time u32 BE, flag6, flag7, flag8, text length, text].
     * [time] is the reminder time (unix seconds, 0 = none). The flag bytes are kept as the watch
     * reported them; new items use 0 (not done, no repeat).
     */
    data class Todo(val id: Int, val text: String, val time: Long = 0, val flags: ByteArray = ByteArray(4)) {
        override fun equals(other: Any?) = other is Todo && id == other.id && text == other.text && time == other.time && flags.contentEquals(other.flags)
        override fun hashCode() = id * 31 + text.hashCode()
    }

    fun todosData(list: List<Todo>): ByteArray {
        val b = java.io.ByteArrayOutputStream()
        val l = list.take(MAX_TODOS)
        b.write(l.size)
        for (t in l) {
            val txt = Features.utf8(t.text, MAX_TODO_BYTES)
            b.write(t.id)
            b.write(t.flags.getOrElse(0) { 0 }.toInt())
            b.write(ByteBuffer.allocate(4).putInt(t.time.toInt()).array())
            b.write(t.flags.getOrElse(1) { 0 }.toInt()); b.write(t.flags.getOrElse(2) { 0 }.toInt()); b.write(t.flags.getOrElse(3) { 0 }.toInt())
            b.write(txt.size); b.write(txt)
        }
        return b.toByteArray()
    }

    /** Reply to a get, op byte included: [01, count, records…]. */
    fun todosReply(p: ByteArray): List<Todo>? {
        if (p.size < 2 || p[0] != 1.toByte()) return null
        val n = p[1].toInt() and 0xFF
        val out = mutableListOf<Todo>()
        var o = 2
        repeat(n) {
            if (o + 10 > p.size) return out
            val len = p[o + 9].toInt() and 0xFF
            if (o + 10 + len > p.size) return out
            val time = ByteBuffer.wrap(p, o + 2, 4).int.toLong() and 0xFFFFFFFFL
            out += Todo(p[o].toInt() and 0xFF, String(p, o + 10, len, Charsets.UTF_8), time, byteArrayOf(p[o + 1], p[o + 6], p[o + 7], p[o + 8]))
            o += 10 + len
        }
        return out
    }

    // ---------------- women's health (9071) ----------------

    /**
     * The 22 data bytes after the [01] of a get reply, kept raw: ten setting bytes (several are
     * on/off switches) and three dates (unix seconds, big-endian; the watch rejects dates before
     * 2000). Which byte is the cycle length is not known yet, so the app only shows these.
     */
    data class WomenHealth(val bytes: List<Int>, val dates: List<Long>)

    fun womenHealthReply(p: ByteArray): WomenHealth? {
        if (p.size < 23 || p[0] != 1.toByte()) return null
        val bb = ByteBuffer.wrap(p).order(ByteOrder.BIG_ENDIAN)
        return WomenHealth((1..10).map { p[it].toInt() and 0xFF }, listOf(11, 15, 19).map { bb.getInt(it).toLong() and 0xFFFFFFFFL })
    }

    // ---------------- camera remote (9069) ----------------

    /**
     * [01] tells the watch the phone camera is open, so its camera page shows the shutter; [00] asks
     * for its state. The shutter itself is a Bluetooth keyboard press over classic Bluetooth
     * ("bt_hid_take_photo"), so it works in any camera app once the watch is paired as an audio device.
     */
    val CAMERA_OPENED = byteArrayOf(1)
    val CAMERA_QUERY = byteArrayOf(0)
}
