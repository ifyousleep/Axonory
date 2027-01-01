package com.ifyou.axonory.ui.forms

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.forms.Filling
import com.ifyou.axonory.forms.Form
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.projects.receivers

@Composable
internal fun FormScreen(editor: Editor) {
    val forms = editor.forms
    val visualBusy = LocalVisualBusy.current
    Lasting(forms.form?.let { FormState(it, forms.path, forms.filling(it), forms.refused, forms.parents) }) { state, live ->
        val form = state.form
        val actions = remember(editor, form.id) {
            FormActions(
                { change -> forms.edit(form, change) },
                { if (!editor.busy) forms.submit() },
                { note -> if (!editor.busy) forms.open(note) },
                { if (!editor.busy) forms.close() },
            )
        }
        val busy = visualBusy || !live
        val writable = live && !editor.busy
        if (form.kind == FormKind.Folder) {
            NewFolderPage(state, busy, actions, writable = writable)
        } else if (form.plain) {
            PathPage(state, !busy, { forms.type(form, it) }, actions, writable = writable)
        } else {
            val board = editor.session.board
            CreationPage(state, remember(board) { board?.receivers.orEmpty() }, busy, actions, writable = writable)
        }
    }
}

/** A form as it stands: what is filled in, what is wrong with it and why it was refused. */
@Immutable
internal class FormState(
    val form: Form,
    val path: TextFieldValue,
    val filling: Filling,
    val refused: String?,
    /** Where a new folder may go. */
    val parents: List<String> = emptyList(),
)

/** What a form asks for. */
@Immutable
internal class FormActions(
    val edit: ((Form) -> Form) -> Unit = {},
    val submit: () -> Unit = {},
    /** Opens what an unconfirmed attempt has made after all. */
    val open: (KnowledgeNote) -> Unit = {},
    val close: () -> Unit = {},
)
