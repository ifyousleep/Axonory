package com.ifyou.axonory.contract

import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.workflow.NoteStore
import com.ifyou.axonory.workflow.Trashed
import com.ifyou.axonory.workflow.WorkflowCommand

/** Another window or device that works in the same vault behind the back of the app. */
class Stranger(store: NoteStore) {
    private val board = BoardController(store)
    fun look(): BoardResult = board.show(null, null)
    fun run(command: WorkflowCommand): BoardResult = board.show(null, command)
    fun trash(): List<Trashed> = checkNotNull(board.trash().items)
}
