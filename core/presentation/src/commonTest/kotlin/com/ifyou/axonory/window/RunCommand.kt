package com.ifyou.axonory.window

import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.workflow.WorkflowCommand

/** A command straight from a step, past the stores of the features. */
internal fun TestWindow.run(command: WorkflowCommand, to: Place? = null) {
    store.steps.commands.run(command, to)
    desk.settle()
}
