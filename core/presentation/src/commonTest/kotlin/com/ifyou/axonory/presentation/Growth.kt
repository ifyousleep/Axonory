package com.ifyou.axonory.presentation

import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val TIMES = 16

/**
 * Equal total work is measured on both sides: TIMES runs of `short` vs one run of `long` (TIMES times longer).
 * Linear work takes ~1×, O(n log n) ~1.3×, and quadratic work ~16×.
 */
private const val LIMIT = 4.0
private const val LEAST = 3
private const val MOST = 12
private const val MILLIS_PER_NANO = 1_000_000.0
private const val TENTHS = 10.0

/** Work that is really too slow must not hold up the other tests. */
private val PATIENCE = 10.seconds

/** Monotonic per-thread CPU clock in nanoseconds, or null when unavailable or disabled. */
internal expect fun threadCpuNanos(): Long?

private inline fun measureCpuNanos(block: () -> Unit): Long {
    val cpuStart = threadCpuNanos()
    val wallStart = TimeSource.Monotonic.markNow()
    block()
    val cpuEnd = if (cpuStart != null) threadCpuNanos() else null
    return elapsedNanos(cpuStart, cpuEnd) { wallStart.elapsedNow().inWholeNanoseconds }
}

/** Select elapsed CPU time only for a valid, increasing pair of readings. */
internal fun elapsedNanos(cpuStart: Long?, cpuEnd: Long?, wallNanos: () -> Long): Long {
    if (cpuStart == null || cpuEnd == null || cpuStart < 0L) return wallNanos().coerceAtLeast(1L)
    val cpu = if (cpuEnd > cpuStart) cpuEnd - cpuStart else 0L
    val elapsed = if (cpu > 0L) cpu else wallNanos()
    return elapsed.coerceAtLeast(1L)
}

private fun formatMillis(nanos: Long): String {
    val tenths = (nanos / MILLIS_PER_NANO * TENTHS).toLong()
    return "${tenths / 10}.${tenths % 10}ms"
}

private fun formatRatio(whole: Long, brief: Long): String {
    val tenths = (whole.toDouble() / brief * TENTHS).toLong()
    return "${tenths / 10}.${tenths % 10}x"
}

internal enum class GrowthVerdict { CONTINUE, PASS, FAIL }

/** At the deadline the completed pairs must decide the result, even if fewer than LEAST rounds fit.
 * The same strict ratio applies regardless of the available time. */
internal fun growthVerdict(round: Int, brief: Long, whole: Long, expired: Boolean): GrowthVerdict {
    val withinLimit = whole < brief * LIMIT
    val finished = expired || round >= MOST
    return when {
        withinLimit && (round >= LEAST || finished) -> GrowthVerdict.PASS
        finished -> GrowthVerdict.FAIL
        else -> GrowthVerdict.CONTINUE
    }
}

/**
 * Fails when [work] grows much faster than its text, which is [pattern] over and over, up to [size] letters.
 * Equal total work is compared on the same machine using thread CPU time so runner contention does not distort
 * the ratio. Both lengths are warmed up before measurement, and the best attempts count.
 */
internal fun assertLinear(pattern: String, size: Int, work: (String) -> Any?) {
    val long = pattern.repeat(size / pattern.length)
    val short = pattern.repeat(size / pattern.length / TIMES)
    var seen = 0
    val runShort: () -> Unit = {
        repeat(TIMES) {
            if (work(short) != null) seen++
        }
    }
    val runLong: () -> Unit = {
        if (work(long) != null) seen++
    }
    val begun = TimeSource.Monotonic.markNow()
    if (work(short) != null) seen++
    val firstLong = measureCpuNanos(runLong)
    if (begun.elapsedNow() > PATIENCE) {
        val firstShort = measureCpuNanos(runShort)
        if (firstLong >= firstShort * LIMIT) {
            fail(
                "Pattern '$pattern' took ${formatMillis(firstShort)} for ${TIMES}x${short.length} letters " +
                    "and ${formatMillis(firstLong)} for ${long.length} (${formatRatio(firstLong, firstShort)}, seen=$seen)",
            )
        }
        return
    }
    var brief = Long.MAX_VALUE
    var whole = Long.MAX_VALUE
    for (round in 1..MOST) {
        if (round % 2 == 1) {
            brief = minOf(brief, measureCpuNanos(runShort))
            whole = minOf(whole, measureCpuNanos(runLong))
        } else {
            whole = minOf(whole, measureCpuNanos(runLong))
            brief = minOf(brief, measureCpuNanos(runShort))
        }
        when (growthVerdict(round, brief, whole, begun.elapsedNow() > PATIENCE)) {
            GrowthVerdict.PASS -> return
            GrowthVerdict.FAIL -> break
            GrowthVerdict.CONTINUE -> Unit
        }
    }
    fail(
        "Pattern '$pattern' took ${formatMillis(brief)} for ${TIMES}x${short.length} letters " +
            "and ${formatMillis(whole)} for ${long.length} (${formatRatio(whole, brief)}, seen=$seen)",
    )
}
