package com.ifyou.axonory.presentation

import platform.posix.CLOCK_THREAD_CPUTIME_ID
import platform.posix.clock_gettime_nsec_np

internal actual fun threadCpuNanos(): Long? {
    val nanos = clock_gettime_nsec_np(CLOCK_THREAD_CPUTIME_ID.toUInt())
    return if (nanos == 0UL || nanos > Long.MAX_VALUE.toULong()) null else nanos.toLong()
}
