package com.ifyou.axonory.presentation

/** What the user was doing when a step failed. The words are chosen by the platform. */
enum class Attempt {
    ASK_DELETE,
    DELETE,
    READ_TRASH,
    CHANGE_TRASH,
    OPEN_FOLDER,
    OPEN_NOTE,
    OPEN_FILE,
    OPEN_CARD,
    OPEN_PROJECT,
    OPEN_LOOSE,
    READ_LISTS,
    CHANGE,
    ASSIGN,
    CREATE,
    CREATE_FOLDER,
    RENAME,
    CAPTURE,
    ENTER,
}

/** What the main thread does after a step. With a cause the step has failed. */
class Then(val cause: Throwable?, val show: () -> Unit)

/** The only writer of the window. It lives on the platform together with the text of the open note. */
interface Queue {
    /** A step is running. Another one would be dropped. */
    val busy: Boolean

    /** Writes the draft of the open note and then runs the work, both away from the main thread. */
    fun step(attempt: Attempt, work: () -> Then, failed: () -> Unit)
}

/** An exception must not cross the border to Swift. */
internal fun <T> safely(work: () -> T, done: (T) -> Unit) = { runCatching(work).fold({ Then(null) { done(it) } }, { Then(it) {} }) }
internal fun <T> Queue.run(attempt: Attempt, work: () -> T, failed: () -> Unit = {}, done: (T) -> Unit) =
    step(attempt, safely(work, done), failed)
