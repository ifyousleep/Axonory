package com.ifyou.axonory.ui

import com.ifyou.axonory.Stage1OwnerPort
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.atomic.AtomicBoolean

/** Bridges [Stage1OwnerPort] onto the window's existing single [Writer] and detached IO dispatcher. */
internal class AndroidStage1Owner(
    private val writer: Writer,
    private val desk: WindowDesk,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : Stage1OwnerPort {
    override val busy: Boolean
        get() = writer.busy

    override fun enter(work: () -> Unit, done: () -> Unit, failed: (String) -> Unit, closed: () -> Unit) {
        if (writer.busy) {
            failed("busy")
            return
        }
        val settled = AtomicBoolean(false)
        val closeHandle = writer.onUiClosed {
            if (settled.compareAndSet(false, true)) closed()
        }
        if (settled.get()) {
            closeHandle.dispose()
            return
        }
        desk.step(
            Attempt.CHANGE,
            {
                work()
                Then(null) {
                    closeHandle.dispose()
                    if (settled.compareAndSet(false, true)) done()
                }
            },
            {
                closeHandle.dispose()
                if (settled.compareAndSet(false, true)) {
                    failed(if (writer.status.unwritten) "draft_failed" else "failed")
                }
            },
        )
    }

    override fun detached(work: () -> Unit, commit: () -> Unit, deliver: () -> Unit, closed: () -> Unit) {
        writer.archive(io) {
            try {
                work()
            } finally {
                writer.afterWrites {
                    commit()
                    writer.showOrClose(deliver, closed)
                }
            }
        }
    }

    override fun recover(work: () -> Unit, done: () -> Unit) {
        writer.afterWrites {
            work()
            done()
        }
    }
}
