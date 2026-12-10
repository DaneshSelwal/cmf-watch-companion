package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.protocol.Features
import org.junit.Assert.assertEquals
import org.junit.Test

class LocationTest {
    @Test fun timeLonLatAltBigEndianTimes1e7() {
        val b = Features.location(0x01020304, 41.2995, 69.2401, 10.0)
        val hex = b.joinToString("") { "%02x".format(it) }
        // time | 69.2401e7 = 692401000 | 41.2995e7 = 412995000 | 10e7 = 100000000
        assertEquals("01020304" + "29453368" + "189dcdb8" + "05f5e100", hex)
    }

    @Test fun westAndSouthAreNegative() {
        val b = Features.location(0, -33.0, -70.0, 0.0)
        assertEquals("d646d900", b.copyOfRange(4, 8).joinToString("") { "%02x".format(it) })  // -70e7
    }
}
