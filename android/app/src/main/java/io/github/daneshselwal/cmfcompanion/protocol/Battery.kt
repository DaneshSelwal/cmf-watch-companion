package io.github.daneshselwal.cmfcompanion.protocol

/** Battery as the watch reports it: payload[0] = level %, payload[1] = 1 while charging (Gadgetbridge). */
data class BatteryInfo(val level: Int, val charging: Boolean) {
    companion object {
        fun parse(p: ByteArray): BatteryInfo? =
            if (p.isEmpty()) null else BatteryInfo(p[0].toInt() and 0xFF, p.size > 1 && p[1] == 0x01.toByte())
    }
}
