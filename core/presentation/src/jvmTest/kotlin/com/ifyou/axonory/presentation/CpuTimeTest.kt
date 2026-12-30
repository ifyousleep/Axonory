package com.ifyou.axonory.presentation

import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CpuTimeTest {
    private val threads = ManagementFactory.getThreadMXBean()

    @Test fun fallsBackWhenThreadCpuTimerIsDisabled() {
        if (!threads.isCurrentThreadCpuTimeSupported) return
        val wasEnabled = threads.isThreadCpuTimeEnabled
        try {
            threads.isThreadCpuTimeEnabled = false
            assertNull(threadCpuNanos())
            threads.isThreadCpuTimeEnabled = true
            val reading = assertNotNull(threadCpuNanos())
            assertTrue(reading >= 0L, "Expected non-negative CPU reading, got $reading")
        } finally {
            threads.isThreadCpuTimeEnabled = wasEnabled
        }
    }
}
