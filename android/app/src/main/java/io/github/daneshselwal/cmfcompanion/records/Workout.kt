package io.github.daneshselwal.cmfcompanion.records

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A decoded workout summary. Layout from Gadgetbridge's CmfWorkoutSummaryParser (little-endian):
 * start u32, duration u16 (s), type u8, avg HR u8, calories u16, steps u32, distance u32 (m),
 * avg pace u16 (s/km), 2+4 unknown, end u32, gps u8, 1 unknown; Pro 2 adds training load u16,
 * aerobic/anaerobic effect u16 (/100), recovery u16 (min), 5 HR-zone minutes u16, score u32 (/1000).
 */
data class WorkoutInfo(
    val start: Long,
    val end: Long,
    val durationSec: Int,
    val typeCode: Int,
    val avgHr: Int?,
    val calories: Int?,
    val steps: Int?,
    val distanceM: Int?,
    val paceSecPerKm: Int?,
    val hasGps: Boolean,
    val trainingLoad: Int? = null,
    val aerobicEffect: Float? = null,
    val anaerobicEffect: Float? = null,
    val recoveryMin: Int? = null,
    val zoneMinutes: List<Int> = emptyList(),
    val score: Int? = null,
) {
    val typeName: String get() = Workouts.typeName(typeCode)
    val isRun: Boolean get() = typeCode in setOf(0x02, 0x03, 0x1B, 0x26)
}

object Workouts {
    val ZONE_NAMES = listOf("Warm-up", "Fat burn", "Aerobic", "Anaerobic", "Maximum")

    fun parse(raw: ByteArray): WorkoutInfo? {
        if (raw.size < 7) return null
        val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val start = b.int.toLong() and 0xFFFFFFFFL
        val duration = b.short.toInt() and 0xFFFF
        val type = b.get().toInt() and 0xFF
        var w = WorkoutInfo(start, start + duration, duration, type, null, null, null, null, null, false)
        if (b.remaining() < 25) return w
        val hr = b.get().toInt() and 0xFF
        val cal = b.short.toInt() and 0xFFFF
        val steps = b.int
        val dist = b.int
        val pace = b.short.toInt() and 0xFFFF
        b.position(b.position() + 6)
        val end = b.int.toLong() and 0xFFFFFFFFL
        val gps = b.get().toInt() == 1
        b.get()
        w = w.copy(
            avgHr = hr.takeIf { it > 0 }, calories = cal, steps = steps, distanceM = dist,
            paceSecPerKm = pace.takeIf { it > 0 }, hasGps = gps, end = if (end > start) end else start + duration,
        )
        if (b.remaining() < 18) return w
        val load = b.short.toInt() and 0xFFFF
        val aer = (b.short.toInt() and 0xFFFF) / 100f
        val ana = (b.short.toInt() and 0xFFFF) / 100f
        val rec = b.short.toInt() and 0xFFFF
        val zones = List(5) { b.short.toInt() and 0xFFFF }
        val score = if (b.remaining() >= 4) Math.round(b.int / 1000f) else null
        return w.copy(trainingLoad = load, aerobicEffect = aer, anaerobicEffect = ana, recoveryMin = rec, zoneMinutes = zones, score = score)
    }

    fun parseHex(hex: String): WorkoutInfo? =
        runCatching { parse(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()) }.getOrNull()

    private val TYPES = mapOf(
        0x01 to "Outdoor walk", 0x02 to "Outdoor run", 0x03 to "Indoor run", 0x04 to "Mountain hike",
        0x05 to "Outdoor cycling", 0x06 to "Jump rope", 0x0D to "Dynamic cycle", 0x0E to "Rower", 0x0F to "Yoga",
        0x10 to "Free training", 0x11 to "Sit-ups", 0x13 to "Strength training", 0x18 to "Cross trainer",
        0x19 to "Indoor walk", 0x1A to "Hiking", 0x1B to "Cross-country run", 0x21 to "Boxing", 0x23 to "Gymnastics",
        0x25 to "Taekwondo", 0x26 to "Treadmill", 0x27 to "Track and field", 0x29 to "Karate", 0x2B to "Cross training",
        0x2C to "Pilates", 0x2E to "Functional training", 0x2F to "Physical training", 0x31 to "Flexibility",
        0x33 to "Latin dance", 0x34 to "Street dance", 0x35 to "Kickboxing", 0x36 to "Ballet", 0x4B to "Core training",
        0x4D to "Fitness gaming", 0x4E to "Fitness exercises", 0x50 to "Tae bo", 0x54 to "Fencing", 0x56 to "Horizontal bar",
        0x57 to "Parallel bar", 0x5C to "HIIT", 0x5F to "Trampoline", 0x66 to "Pull-ups", 0x67 to "Push-ups", 0x68 to "Plank",
        0x6A to "High jump", 0x6C to "Long jump", 0x72 to "Indoor cycling", 0x73 to "Stair stepper", 0x74 to "CrossFit",
        0x75 to "Kendo", 0x76 to "Belly dance", 0x77 to "Jazz dance", 0x78 to "Dance", 0x92 to "Cool-down",
        0x94 to "Aerobic exercise", 0x95 to "Rolling", 0x99 to "Battle rope", 0x9A to "Smith machine", 0x9B to "Zumba",
        0x9E to "Javelin", 0x9F to "Dumbbell",
    )

    fun typeName(code: Int): String = TYPES[code] ?: "Workout (type $code)"

    /** CMF sleep stage codes (Gadgetbridge): 1 deep, 2 light, 3 REM; anything else shown as awake. */
    fun sleepStageName(code: Int): String = when (code) {
        1 -> "Deep"; 2 -> "Light"; 3 -> "REM"; else -> "Awake"
    }
}
