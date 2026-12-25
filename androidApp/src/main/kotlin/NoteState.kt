package com.ifyou.axonory

import android.os.Bundle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.vault.*

/** What the status line may claim about the text on the screen. */
internal enum class Phase(val label: String) {
    SAVED("Сохранено"), CHANGED("Есть изменения"), WRITING("Запись черновика…"),
    DRAFT("Черновик записан"), RESTORED("Восстановлен черновик"), SAVING("Сохранение…")
}

/** A state that needs a decision and therefore stays on the screen. */
internal enum class Trouble { DRAFT, CONFLICT, SAVE }

/** Projection of a Document for the editor. The core decides on drafts, revisions and conflicts. */
internal data class NoteStatus(
    val phase: Phase = Phase.SAVED,
    val conflict: Boolean = false,
    val missing: Boolean = false,
    /** The text belongs to the user. A conflict without a draft shows the disk version. */
    val own: Boolean = false,
    /** The last draft write failed, so the text exists only in memory. */
    val unwritten: Boolean = false,
    /** The user tried to leave with an unwritten draft. */
    val leaving: Boolean = false,
    val failure: String? = null
) {
    val trouble get() = when {
        unwritten -> Trouble.DRAFT
        conflict -> Trouble.CONFLICT
        failure != null -> Trouble.SAVE
        else -> null
    }

    fun typed() = copy(phase = Phase.CHANGED, own = true)

    fun checkpointed(doc: Document, value: String): NoteStatus {
        val clean = value == doc.body
        return copy(phase = if (clean) Phase.SAVED else Phase.DRAFT, conflict = doc.conflict, missing = doc.missing,
            own = !clean || doc.hasDraft, unwritten = false, leaving = false, failure = failure.takeUnless { clean })
    }

    fun rejected(leaving: Boolean = false) =
        copy(phase = Phase.CHANGED, own = true, unwritten = true, leaving = leaving || this.leaving)

    /** Latest means that nothing was typed while the save ran. */
    fun finished(outcome: Outcome, latest: Boolean): NoteStatus {
        val doc = outcome.document
        return when {
            outcome.success -> NoteStatus(if (latest) Phase.SAVED else Phase.CHANGED, own = !latest)
            else -> copy(phase = if (latest && outcome.drafted) Phase.DRAFT else Phase.CHANGED, conflict = doc.conflict,
                missing = doc.missing, own = true, unwritten = !outcome.drafted, failure = outcome.message)
        }
    }

    /** A choice that could not be carried out leaves the text as it is. Copying writes its draft on the way. */
    fun settled(outcome: Outcome, copied: String? = null) = when {
        !outcome.drafted -> rejected()
        copied != null -> checkpointed(outcome.document, copied)
        else -> this
    }

    companion object {
        fun opened(doc: Document): NoteStatus {
            val restored = doc.initial != doc.body
            return NoteStatus(if (restored) Phase.RESTORED else Phase.SAVED, doc.conflict, doc.missing,
                own = restored || doc.hasDraft)
        }
    }
}

/** Showing or hiding the header moves the text, the caret stays at the same character. */
internal fun TextFieldValue.withText(next: String): TextFieldValue {
    val shift = next.length - text.length
    val same = if (shift > 0) next.endsWith(text) else text.endsWith(next)
    if (!same) return TextFieldValue(next)
    return TextFieldValue(next, TextRange((selection.start + shift).coerceAtLeast(0),
        (selection.end + shift).coerceAtLeast(0)))
}

/** The names that only a folder of the user refuses are left to the vault, which knows its own kind. */
private fun pathProblem(vaultId: String, path: String) =
    CardRules.pathFlaw(vaultId, path, strict = false, portable = false, board = null, moving = null)?.text

/** One form for a new note and for moving the open one. The core checks the folder and collisions. */
internal data class PathForm(
    val initial: String, val moving: Boolean, val input: TextFieldValue, val error: String? = null,
    /** Where the note lies now. */
    val current: String? = null
) {
    val path get() = input.text.trim()
    val changed get() = input.text != initial
    fun problem(vaultId: String) = error ?: pathProblem(vaultId, path)
    fun ready(vaultId: String) = path.isNotEmpty() && path != current && pathProblem(vaultId, path) == null

    companion object {
        private fun form(path: String, moving: Boolean) = PathForm(path, moving,
            TextFieldValue(path, TextRange(path.length - path.substringAfterLast('/').length, path.length - 3)))

        /** The name may be only a proposal. Nothing is renamed until the user agrees. */
        fun move(id: DocumentId, name: String = id.name) =
            form(Paths.child(id.folder, name), true).copy(current = id.path)

        fun create(folder: String, files: List<Item>): PathForm {
            val taken = files.map { it.name.lowercase() }.toSet()
            val name = generateSequence(1) { it + 1 }.map { if (it == 1) "Новая заметка.md" else "Новая заметка $it.md" }
                .first { it.lowercase() !in taken }
            return form(Paths.child(folder, name), false)
        }
    }
}

/** From the nearest folder up to the root. */
internal fun ancestors(folder: String) =
    generateSequence(folder) { if (it.isEmpty()) null else Paths.parent(it) }.drop(1).toList()

/** The window restores the current screen after the process ends. Text comes back from the draft, never from here. */
internal data class Place(
    val vault: String?, val section: Section, val folder: String,
    val project: String? = null, val task: String? = null, val taskFromNote: Boolean = false, val review: String? = null,
    val note: String? = null, val source: Boolean = false,
    val start: Int = 0, val end: Int = 0, val anchor: Int = 0,
    val loose: Boolean = false, val atNotes: Set<String> = emptySet()
) {
    fun bundle() = Bundle().apply {
        putString("vault", vault)
        putString("section", section.name)
        putString("folder", folder)
        putString("project", project)
        putString("task", task)
        putBoolean("taskFromNote", taskFromNote)
        putString("review", review)
        putString("note", note)
        putBoolean("source", source)
        putBoolean("loose", loose)
        putStringArray("atNotes", atNotes.toTypedArray())
        putIntArray("position", intArrayOf(start, end, anchor))
    }

    companion object {
        fun from(data: Bundle?): Place? {
            val section = Section.entries.find { it.name == data?.getString("section") } ?: return null
            val position = data?.getIntArray("position")?.takeIf { it.size == 3 } ?: return null
            return Place(data.getString("vault"), section, data.getString("folder").orEmpty(), data.getString("project"),
                data.getString("task"), data.getBoolean("taskFromNote"), data.getString("review"),
                data.getString("note"), data.getBoolean("source"), position[0], position[1], position[2],
                data.getBoolean("loose"), data.getStringArray("atNotes").orEmpty().toSet())
        }
    }
}
