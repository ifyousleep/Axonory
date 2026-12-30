package com.ifyou.axonory.presentation

import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.measureTime

private const val TIMES = 8

/** Linear work takes 8 times as long for a text 8 times as long, and quadratic work 64 times. */
private const val LIMIT = 16.0
private const val LEAST = 3
private const val MOST = 12

/** Work that is really too slow must not hold up the other tests. */
private val PATIENCE = 10.seconds

/**
 * Fails when [work] grows much faster than its text, which is [pattern] over and over, up to [size] letters.
 * Two lengths are compared on the same machine, so a slow one does not matter. Other work on it only ever adds time:
 * the best attempts count, and there are more of them while the growth looks wrong.
 */
internal fun assertLinear(pattern: String, size: Int, work: (String) -> Unit) {
    val long = pattern.repeat(size / pattern.length)
    val short = pattern.repeat(size / pattern.length / TIMES)
    work(short)
    var (brief, whole) = Duration.INFINITE to Duration.INFINITE
    val begun = TimeSource.Monotonic.markNow()
    for (round in 1..MOST) {
        brief = minOf(brief, measureTime { work(short) })
        whole = minOf(whole, measureTime { work(long) })
        if (round >= LEAST && whole < brief * LIMIT) return
        if (begun.elapsedNow() > PATIENCE) break
    }
    fail("Pattern '$pattern' took $brief for ${short.length} letters and $whole for ${long.length}")
}
