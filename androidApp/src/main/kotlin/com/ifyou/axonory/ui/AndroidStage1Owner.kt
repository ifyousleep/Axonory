package com.ifyou.axonory.ui

import com.ifyou.axonory.Stage1OwnerPort
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** Bridges [Stage1OwnerPort] onto the window's existing single [Writer] and detached IO dispatcher. */
internal class AndroidStage1Owner(
    private val writer: Writer,
    private val desk: WindowDesk,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : Stage1OwnerPort {
    override val busy: Boolean
        get() = writer.busy

    override fun enter(work: () -> Unit, done: () -> Unit, failed: () -> Unit) {
        desk.step(
            Attempt.CHANGE,
            {
                work()
                Then(null, done)
            },
            failed,
        )
    }

    override fun commit(work: () -> Unit, done: () -> Unit) {
        writer.afterWrites {
            work()
            writer.show(done)
        }
    }

    override fun detached(work: () -> Unit, done: () -> Unit) {
        val job = writer.archive(io) { work() }
        job.invokeOnCompletion { writer.show(done) }
    }
}
