package com.ifyou.axonory.presentation

import java.lang.management.ManagementFactory

private val threads = ManagementFactory.getThreadMXBean()

internal actual fun threadCpuNanos(): Long? {
    if (!threads.isCurrentThreadCpuTimeSupported || !threads.isThreadCpuTimeEnabled) return null
    return threads.currentThreadCpuTime.takeIf { it >= 0L }
}
