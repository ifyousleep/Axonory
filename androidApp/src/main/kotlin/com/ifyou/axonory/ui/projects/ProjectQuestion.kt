package com.ifyou.axonory.ui.projects

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.cards.Asking
import com.ifyou.axonory.knowledge.projects
import com.ifyou.axonory.texts.assignHint
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.ui.common.Picker

/** Asked over the open note or over the list without projects. */
@Composable
internal fun ProjectQuestion(form: Asking, keep: () -> Unit, create: (id: String) -> Unit, assign: (id: String, project: String) -> Unit) {
    Picker(
        stringResource(R.string.projects_picker_for, form.note.displayTitle),
        form.board.receivers,
        form.note.project,
        { it },
        keep,
        form.note.assignHint,
        create = { create(form.note.version.noteId) },
    ) { assign(form.note.version.noteId, it) }
}
