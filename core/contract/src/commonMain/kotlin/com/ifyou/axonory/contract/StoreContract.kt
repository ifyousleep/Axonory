package com.ifyou.axonory.contract

import com.ifyou.axonory.knowledge.FileRef
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.NewNote
import com.ifyou.axonory.workflow.NoteField
import com.ifyou.axonory.workflow.NoteStore
import com.ifyou.axonory.workflow.ThoughtDraft
import com.ifyou.axonory.workflow.Written

/** What the scenarios rely on, whatever keeps the notes. The same steps run in memory and on the files of both platforms. */
object StoreContract {
    /** Open gives the store again as after a restart. The first one is empty. Throws at the first step that differs. */
    @Throws(IllegalStateException::class)
    fun verify(open: () -> NoteStore) {
        var store = open()

        fun same(expected: Any?, found: Any?, step: String) = check(expected == found) { "$step: expected $expected, found $found" }
        fun Written.ok(step: String): KnowledgeNote {
            same(Status.OK, status, step)
            return checkNotNull(note) { "$step: no note" }
        }

        /** What the user gave. The time of the last change is the business of the store. */
        fun KnowledgeNote.words() = properties - "updated"
        fun KnowledgeNote.dates(since: KnowledgeNote, step: String) {
            same(since.property("created"), property("created"), "$step: the day of creation")
            check(property("updated") is Property.Scalar) { "$step: the time of the change" }
        }

        // Follows the store by its updates alone. Every scan has to find the same.
        var followed: MutableMap<String, KnowledgeNote>? = null
        fun all(): Map<String, KnowledgeNote> {
            val known = followed
            if (known != null) {
                same(Status.OK, store.update({ known[it.version.noteId] = it }, { known.remove(it) }).status, "update")
            } else {
                val recalled = mutableMapOf<String, KnowledgeNote>()
                if (store.recall { recalled[it.version.noteId] = it }) followed = recalled
            }
            val found = mutableMapOf<String, KnowledgeNote>()
            val scan = store.scan { check(found.put(it.version.noteId, it) == null) { "a note was visited twice" } }
            same(Status.OK, scan.status, "scan")
            same(0, scan.skipped.size, "skipped notes")
            followed?.let { same(found.toMap(), it.toMap(), "notes known without a scan") }
            for (note in found.values) check(store.holds(note.version)) { "holds ${note.path}" }
            val stopped = store.scan({ _, _ -> false }) {}
            check(stopped.status == Status.OK || stopped.problem?.reason == Reason.STOPPED) { "a stopped scan: ${stopped.problem}" }
            followed = found
            return found.toMap()
        }
        fun bin(): List<Version> {
            val found = mutableListOf<Version>()
            same(Status.OK, store.trash { version, _, _ -> found += version }.status, "trash")
            return found
        }

        /** Nothing may depend on what the store remembers. */
        fun restart(step: String) {
            val before = all().mapValues { it.value.version }
            store = open()
            followed = null
            same(before, all().mapValues { it.value.version }, "$step after a restart")
        }

        same(emptyMap<String, KnowledgeNote>(), all(), "a new store")
        val ids = List(4) { "0000000$it-0000-4000-8000-000000000000" }
        val (home, task, thought, other) = ids

        // New notes keep their words.
        val project = store.create(home, "Дом.md", NewNote.Project("Дом: 'ёж' # 1")).ok("a project")
        same(
            mapOf("type" to "project", "project" to "Дом: 'ёж' # 1").mapValues {
                Property.Scalar(it.value)
            },
            project.properties,
            "a project",
        )
        val card = store.create(task, "Чай.md", NewNote.Task("Чай \"мёд\"", "Дом: 'ёж' # 1", Priority.LOW)).ok("a task")
        same(
            listOf("task", "Чай \"мёд\"", project.project, TaskStatus.OPEN, Priority.LOW),
            listOf(card.type, card.title, card.project, card.status, card.priority),
            "a task",
        )
        val text = store.create(thought, "Мысль.md", NewNote.Thought("---\nпервая\n\nвторая 🌿")).ok("a thought")
        checkNotNull(text.inboxPreview) { "a thought must be in the Inbox" }
        for (note in listOf(card, text)) {
            check(note.property("created") is Property.Scalar) { "a new note: the day of creation" }
            same(note.property("created"), note.property("updated"), "a new note has not been changed yet")
        }
        same(
            mapOf(home to project.version, task to card.version, thought to text.version),
            all().mapValues {
                it.value.version
            },
            "the scan",
        )
        same("Чай.md", card.path, "a path")
        restart("new notes")

        // An id and a path belong to one note, whatever the case and the form of the letters.
        same(Status.CONFLICT, store.create(home, "Новый.md", NewNote.Thought("а")).status, "a taken id")
        same(Status.CONFLICT, store.create(other, "дом.md", NewNote.Thought("а")).status, "a taken path")
        same(3, all().size, "notes after refused creations")

        // A step names the version it saw, and nothing else changes.
        val done = store.change(card, mapOf(NoteField.STATUS to "done", NoteField.TITLE to "Чай: готов")).ok("a change")
        same(
            listOf(task, "Чай.md", TaskStatus.DONE, "Чай: готов", Priority.LOW, card.project),
            listOf(done.version.noteId, done.path, done.status, done.title, done.priority, done.project),
            "a change",
        )
        done.dates(card, "a change")
        check(done.version != card.version) { "a change must give a new version" }
        val bare = store.change(done, mapOf(NoteField.PRIORITY to null)).ok("a priority taken away")
        same(done.words() - "priority", bare.words(), "a priority taken away")
        val ranked = store.change(bare, mapOf(NoteField.PRIORITY to Priority.LOW.token)).ok("a priority again")
        same(done.words(), ranked.words(), "a priority again")
        ranked.dates(card, "a priority again")
        same(Status.CONFLICT, store.change(card, mapOf(NoteField.PRIORITY to Priority.HIGH.token)).status, "a change of an old version")
        same(Status.CONFLICT, store.delete(card.version).status, "a deletion of an old version")
        same(ranked.version, all().getValue(task).version, "a note after refused steps")
        same(text.inboxPreview, all().getValue(thought).inboxPreview, "an untouched note")
        val choice = mapOf(
            NoteField.TYPE to "task",
            NoteField.STATUS to "open",
            NoteField.TITLE to "Мысль",
            NoteField.PROJECT to "Дом: 'ёж' # 1",
            NoteField.PRIORITY to Priority.HIGH.token,
        )
        val filed = store.change(text, choice).ok("new properties")
        same(
            listOf("task", "Мысль", Priority.HIGH, null),
            listOf(filed.type, filed.title, filed.priority, filed.inboxPreview),
            "new properties",
        )
        filed.dates(text, "new properties")
        restart("changes")

        // What was filed goes back as it was, once and only from the version that the filing has left.
        same(Status.CONFLICT, store.unfile(text.version, "Мысль.md").status, "a return of an old version")
        same(Status.CONFLICT, store.unfile(filed.version, "дом.md").status, "a return to a taken path")
        same(filed.version, all().getValue(thought).version, "a note after refused returns")
        val unfiled = store.unfile(filed.version, "Мысль.md").ok("a return")
        same(
            listOf(thought, "Мысль.md", text.properties, text.inboxPreview, text.lead),
            listOf(unfiled.version.noteId, unfiled.path, unfiled.properties, unfiled.inboxPreview, unfiled.lead),
            "a return",
        )
        check(unfiled.version.revision != filed.version.revision) { "a return must give a new revision" }
        same(Status.FAILED, store.unfile(unfiled.version, "Мысль.md").status, "a return of a thought that is back")
        same(Status.FAILED, store.unfile(ranked.version, "Чай.md").status, "a return of a task that was no thought")
        restart("a return")
        val again = store.change(unfiled, choice).ok("a second filing")
        same(filed.words(), again.words(), "a second filing")

        // Another path changes neither the note nor its id. The old version and a taken path are refused.
        val moved = store.move(again.version, "Мысль о доме.md").ok("a move")
        same(
            listOf(thought, "Мысль о доме.md", again.properties, again.lead),
            listOf(moved.version.noteId, moved.path, moved.properties, moved.lead),
            "a move",
        )
        check(moved.version.revision != again.version.revision) { "a move must give a new revision" }
        same(Status.CONFLICT, store.move(again.version, "Ещё.md").status, "a move of an old version")
        same(Status.CONFLICT, store.move(moved.version, "дом.md").status, "a move to a taken path")
        same(moved.version, all().getValue(thought).version, "a note after refused moves")
        restart("a move")

        // Asking for a path changes nothing, and the answer is the one that a move would get.
        same(Status.OK, store.vacant(moved.version, "Ещё.md").status, "a free path")
        same(Status.CONFLICT, store.vacant(again.version, "Ещё.md").status, "a path for an old version")
        same(Status.CONFLICT, store.vacant(moved.version, moved.path).status, "the path that the note has")
        same(Reason.PATH_TAKEN, store.vacant(moved.version, "дом.md").problem?.reason, "a path of another note")
        // A note without links has none to change, and an old version is refused before that.
        same(Status.FAILED, store.relink(moved, mapOf(0 to "Дом")).status, "another target for a missing link")
        same(Status.CONFLICT, store.relink(again, mapOf(0 to "Дом")).status, "another target in an old version")
        same(moved.version, all().getValue(thought).version, "a note after refused links")
        same(emptyList<FileRef>(), store.attachments(), "attachments of a new store")

        // The trash keeps a note until it is purged. Repeated steps do no harm.
        same(Status.OK, store.delete(ranked.version).status, "a deletion")
        same(Status.OK, store.delete(ranked.version).status, "a repeated deletion")
        same(setOf(home, thought), all().keys, "notes after a deletion")
        same(listOf(task), bin().map { it.noteId }, "the trash")
        same(Status.CONFLICT, store.create(task, "Ещё.md", NewNote.Thought("а")).status, "the id of a deleted note")
        restart("a deletion")
        same(listOf(task), bin().map { it.noteId }, "the trash after a restart")

        val unranked = store.create(other, "чай.md", NewNote.Task("На месте", "Дом: 'ёж' # 1", null)).ok("an unranked task")
        same(TaskStatus.OPEN, unranked.status, "a task without priority")
        same(false, "priority" in unranked.properties, "an omitted priority")
        val back = store.restore(bin().single()).ok("a restoration")
        check(back.path != "Чай.md") { "a restored note must not take the path of another" }
        same(task to ranked.properties, back.version.noteId to back.properties, "a restoration")
        same(emptyList<Version>(), bin(), "the trash after a restoration")
        same(setOf(home, task, thought, other), all().keys, "notes after a restoration")

        same(Status.OK, store.delete(back.version).status, "a second deletion")
        val item = bin().single()
        same(Status.OK, store.purge(item).status, "a purge")
        same(Status.OK, store.purge(item).status, "a repeated purge")
        same(emptyList<Version>(), bin(), "the trash after a purge")
        same(setOf(home, thought, other), all().keys, "notes after a purge")
        restart("a purge")
        same(unranked.properties, all().getValue(other).properties, "an unranked task after a restart")

        // A note of a project is not in the Inbox and keeps its words when the project changes.
        val fifth = "00000005-0000-4000-8000-000000000000"
        val note = store.create(fifth, "Рецепт.md", NewNote.Filed("Рецепт: 'чай'", "Дом: 'ёж' # 1")).ok("a note")
        same(
            listOf("note", "Рецепт: 'чай'", project.project, null, true),
            listOf(note.type, note.title, note.project, note.inboxPreview, note.plain),
            "a note",
        )
        val given = store.change(note, mapOf(NoteField.PROJECT to "Сад")).ok("another project")
        same(
            listOf(fifth, "Рецепт.md", note.title, "Сад", note.type, note.lead),
            listOf(given.version.noteId, given.path, given.title, given.project, given.type, given.lead),
            "another project",
        )
        restart("another project")

        same(emptySet<String>(), store.drafts(), "notes with unsaved text")

        // An unsent thought draft survives restarts without appearing among notes or in the trash.
        same(null, store.thoughtDraft(), "no initial thought draft")
        val beforeDraft = all().keys
        val binBeforeDraft = bin()
        val draftText = "Мысль 🌱\n\n---\nвторая строка"
        check(store.keepThoughtDraft(ThoughtDraft(draftText))) { "store thought draft" }
        same(ThoughtDraft(draftText), store.thoughtDraft(), "thought draft before restart")
        store = open()
        followed = null
        same(ThoughtDraft(draftText), store.thoughtDraft(), "thought draft after restart")
        same(beforeDraft, all().keys, "notes unchanged by thought draft")
        same(binBeforeDraft, bin(), "trash unchanged by thought draft")
        check(store.keepThoughtDraft(ThoughtDraft("   \n"))) { "blank clears thought draft" }
        same(null, store.thoughtDraft(), "cleared thought draft")
        store = open()
        followed = null
        same(null, store.thoughtDraft(), "cleared thought draft after restart")
        check(store.keepThoughtDraft(ThoughtDraft(draftText))) { "store thought draft again" }
        check(store.keepThoughtDraft(null)) { "null clears thought draft" }
        store = open()
        followed = null
        same(null, store.thoughtDraft(), "null-cleared thought draft after restart")

        // A draft whose capture operation ID already exists in the vault is discarded on restore.
        val sixth = "00000006-0000-4000-8000-000000000000"
        check(store.keepThoughtDraft(ThoughtDraft(draftText, sixth))) { "store thought draft with op id" }
        store = open()
        followed = null
        same(ThoughtDraft(draftText, sixth), store.thoughtDraft(), "thought draft with op id after restart")
        store.create(sixth, "Повтор.md", NewNote.Thought(draftText)).ok("publish thought without clearing draft")
        store = open()
        followed = null
        same(null, store.thoughtDraft(), "completed thought draft dropped after restart")
    }
}
