package com.ifyou.axonory.presentation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

class GrowthClockTest {
    @Test fun increasingCpuReadingsWin() {
        assertEquals(42L, elapsedNanos(100L, 142L) { fail("Wall clock must not be used") })
    }

    @Test fun missingOrNonIncreasingCpuReadingsUseWallTime() {
        val readings = listOf(null to null, null to 100L, 100L to null, 100L to 100L, 100L to 99L, -1L to 100L)
        for ((start, end) in readings) {
            assertEquals(500L, elapsedNanos(start, end) { 500L })
        }
        assertEquals(1L, elapsedNanos(null, null) { 0L })
    }
}
