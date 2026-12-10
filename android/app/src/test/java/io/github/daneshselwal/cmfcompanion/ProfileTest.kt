package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.protocol.Features
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class ProfileTest {
    @Test fun bytesAreHeightWeightAgeMale() {
        assertArrayEquals(byteArrayOf(175.toByte(), 72, 26, 1), Features.profile(175, 72, 26, true))
        assertArrayEquals(byteArrayOf(160.toByte(), 55, 30, 0), Features.profile(160, 55, 30, false))
    }

    @Test fun outOfRangeIsClamped() {
        assertArrayEquals(byteArrayOf(120.toByte(), 30, 5, 1), Features.profile(50, 10, 1, true))
    }
}
