package com.ifyou.axonory.presentation

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled

/** The queue of a window, run by hand. Whatever may happen before a step or after it can be put there. */
internal open class Desk : Queue {
    // A test has no main thread of its own.
    init { isAssertOnMainThreadEnabled = false }

    final override var busy = false
        private set
    val failures = mutableListOf<Attempt>()
    private var waiting: (() -> Unit)? = null

    override fun step(attempt: Attempt, work: () -> Then?, failed: () -> Unit) {
        check(!busy)
        busy = true
        waiting = {
            val then = work()
            busy = false
            if (then == null) {
                failures += attempt
                failed()
            } else then.show()
        }
    }

    fun settle() {
        while (true) (waiting ?: return).also { waiting = null }()
    }
}
