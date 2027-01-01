package com.ifyou.axonory.presentation

import kotlin.test.Test
import kotlin.test.assertEquals

class GrowthVerdictTest {
    @Test fun passingMeasurementsAtTheDeadlineStayPassing() {
        // Actual CI failure: two completed pairs, 1.15x growth, deadline reached before round three.
        assertEquals(GrowthVerdict.PASS, growthVerdict(2, 1_466_700_000, 1_680_400_000, expired = true))
        assertEquals(GrowthVerdict.PASS, growthVerdict(1, 100, 399, expired = true))
    }

    @Test fun deadlineDoesNotRelaxTheRatio() {
        assertEquals(GrowthVerdict.FAIL, growthVerdict(2, 100, 400, expired = true))
        assertEquals(GrowthVerdict.FAIL, growthVerdict(2, 100, 1600, expired = true))
        assertEquals(GrowthVerdict.FAIL, growthVerdict(12, 100, 400, expired = false))
    }

    @Test fun ordinaryRoundsKeepTheirMinimumAndRetrySlowMeasurements() {
        assertEquals(GrowthVerdict.CONTINUE, growthVerdict(2, 100, 110, expired = false))
        assertEquals(GrowthVerdict.PASS, growthVerdict(3, 100, 110, expired = false))
        assertEquals(GrowthVerdict.CONTINUE, growthVerdict(3, 100, 800, expired = false))
    }
}
