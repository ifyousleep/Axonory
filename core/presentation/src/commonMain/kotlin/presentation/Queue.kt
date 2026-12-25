package com.ifyou.axonory.presentation

/** What the user was doing when a step failed. The words are chosen by the platform. */
enum class Attempt { ASK_DELETE, DELETE, READ_TRASH, CHANGE_TRASH }

/** What the main thread does after a step. */
class Then(val show: () -> Unit)

/** The only writer of the window. It lives on the platform together with the text of the open note. */
interface Queue {
    /** A step is running. Another one would be dropped. */
    val busy: Boolean

    /** Writes the draft of the open note and then runs the work, both away from the main thread.
     * The work answers with what the main thread does next, or with null when it has failed. */
    fun step(attempt: Attempt, work: () -> Then?, failed: () -> Unit)
}

/** An exception must not cross the border to Swift. */
internal fun <T> Queue.run(attempt: Attempt, work: () -> T, failed: () -> Unit = {}, done: (T) -> Unit) =
    step(attempt, { runCatching(work).map { Then { done(it) } }.getOrNull() }, failed)
