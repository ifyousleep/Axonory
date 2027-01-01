package com.ifyou.axonory.contract

import com.ifyou.axonory.knowledge.FileRef
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.leadLine
import com.ifyou.axonory.search.BodyMatches
import com.ifyou.axonory.search.extractSnippet
import com.ifyou.axonory.search.indexTokens
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.vault.nfc
import com.ifyou.axonory.workflow.NewNote
import com.ifyou.axonory.workflow.NoteField
import com.ifyou.axonory.workflow.NoteStore
import com.ifyou.axonory.workflow.Scan
import com.ifyou.axonory.workflow.ThoughtDraft
import com.ifyou.axonory.workflow.Written
import kotlin.time.Instant

/** Notes in memory, without files and without Markdown. */
class MemoryStore : NoteStore {
    override val identity = "memory"
    val notes = linkedMapOf<String, KnowledgeNote>()
    val bin = linkedMapOf<String, KnowledgeNote>()

    /** What the last change of every note has replaced. */
    private val previous = mutableMapOf<String, KnowledgeNote>()

    /** Refuses a step before anything changes. */
    var refuse: (path: String) -> Status? = { null }
    private var thought: ThoughtDraft? = null
    private var clock = 0L

    private fun version(id: String, path: String) = Version(checkNotNull(Paths.document(identity, path)), id, (++clock).toString())

    /** Every step takes a second, and the next version number is the time of its step. */
    private fun time() = Instant.fromEpochSeconds(NOON + clock).toString()
    private fun samePath(one: String, other: String) = nfc(one).lowercase() == nfc(other).lowercase()
    private fun taken(path: String) = notes.values.any { samePath(it.path, path) }
    private fun put(id: String, path: String, fields: Map<String, String>, preview: String?, lead: String? = preview?.let(::leadLine)) =
        Written(
            Status.OK,
            KnowledgeNote(
                version(id, path),
                fields.mapValues { Property.Scalar(it.value) },
                false,
                emptyList(),
                preview.takeIf { fields["type"] == "note" && fields["status"] == "inbox" },
                lead,
            ).also { notes[id] = it },
        )

    override fun recall(visit: (KnowledgeNote) -> Unit) = refuse("") == null && scan(null, visit).status == Status.OK
    override fun scan(watch: ((Int, Int) -> Boolean)?, visit: (KnowledgeNote) -> Unit): Scan {
        refuse("")?.let { return Scan(it) }
        scans++
        notes.values.forEach(visit)
        seen = notes.toMap()
        return Scan(Status.OK)
    }

    var scans = 0
    private var seen: Map<String, KnowledgeNote>? = null
    override fun update(visit: (KnowledgeNote) -> Unit, gone: (String) -> Unit): Scan {
        val last = seen ?: return Scan(Status.CONFLICT)
        refuse("")?.let { return Scan(it) }
        notes.values.filter { last[it.version.noteId] !== it }.forEach(visit)
        (last.keys - notes.keys).forEach(gone)
        seen = notes.toMap()
        return Scan(Status.OK)
    }

    override fun holds(version: Version) = notes[version.noteId]?.version == version

    override fun create(noteId: String, path: String, content: NewNote): Written {
        refuse(path)?.let { return Written(it) }
        if (noteId in notes || noteId in bin || taken(path)) return Written(Status.CONFLICT)
        val dates = time().let { mapOf("created" to it, "updated" to it) }
        return when (content) {
            is NewNote.Project -> put(noteId, path, mapOf("type" to "project", "project" to content.name), null)

            is NewNote.Task -> put(
                noteId,
                path,
                dates + buildMap {
                    put("type", "task")
                    put("title", content.title)
                    put("project", content.project)
                    put("status", "open")
                    content.priority?.let { put("priority", it.token) }
                },
                null,
            )

            is NewNote.Filed -> put(
                noteId,
                path,
                dates + mapOf(
                    "type" to "note",
                    "title" to content.title,
                    "project" to content.project,
                    "status" to "filed",
                ),
                content.title,
            )

            is NewNote.Thought -> put(noteId, path, dates + mapOf("type" to "note", "status" to "inbox"), content.text)
        }
    }

    override fun change(note: KnowledgeNote, fields: Map<NoteField, String?>): Written {
        refuse(note.path)?.let { return Written(it) }
        val old = notes[note.version.noteId]?.takeIf { it.version == note.version } ?: return Written(Status.CONFLICT)
        val values = old.properties.mapValues { (it.value as Property.Scalar).value }.toMutableMap()
        for ((field, value) in fields) if (value == null) values -= field.key else values[field.key] = value
        if (values["type"] != "project") values["updated"] = time()
        previous[old.version.noteId] = old
        return put(note.version.noteId, note.path, values, old.inboxPreview, old.lead)
    }

    override fun unfile(version: Version, path: String): Written {
        val now = notes[version.noteId]?.takeIf { it.version == version } ?: return Written(Status.CONFLICT)
        refuse(now.path)?.let { return Written(it) }
        if (notes.values.any { it !== now && samePath(it.path, path) }) {
            return Written(Status.CONFLICT, problem = Problem(path, Reason.PATH_TAKEN))
        }
        val old = previous[version.noteId]?.takeIf { it.inboxPreview != null } ?: return Written(Status.FAILED)
        previous[version.noteId] = now
        return Written(Status.OK, old.copy(version = version(version.noteId, now.path)).also { notes[version.noteId] = it })
    }

    override fun accepts(note: KnowledgeNote, fields: Map<NoteField, String?>) = holds(note.version)

    override fun move(version: Version, path: String): Written {
        refuse(path)?.let { return Written(it) }
        val old = notes[version.noteId]?.takeIf { it.version == version } ?: return Written(Status.CONFLICT)
        notes -= version.noteId
        if (taken(path)) return Written(Status.CONFLICT, problem = Problem(path, Reason.PATH_TAKEN)).also { notes[version.noteId] = old }
        return Written(Status.OK, old.copy(version = version(version.noteId, path)).also { notes[version.noteId] = it })
    }

    override fun vacant(version: Version, path: String): Written {
        if (!holds(version) || path == version.address.path) return Written(Status.CONFLICT)
        if (notes.values.any { it.version != version && samePath(it.path, path) }) {
            return Written(Status.CONFLICT, problem = Problem(path, Reason.PATH_TAKEN))
        }
        return Written(Status.OK)
    }

    override fun relink(note: KnowledgeNote, targets: Map<Int, String>): Written {
        refuse(note.path)?.let { return Written(it) }
        val old = notes[note.version.noteId]?.takeIf { it.version == note.version } ?: return Written(Status.CONFLICT)
        if (targets.isEmpty() || targets.keys.any { it !in old.links.indices }) return Written(Status.FAILED)
        val links = old.links.mapIndexed { i, link -> targets[i]?.let { link.copy(target = it) } ?: link }
        previous[old.version.noteId] = old
        return Written(
            Status.OK,
            old.copy(version = version(old.version.noteId, old.path), links = links).also { notes[old.version.noteId] = it },
        )
    }

    /** What a test puts beside the notes. */
    val files = mutableListOf<FileRef>()
    override fun attachments(): List<FileRef> = files.toList()

    override fun delete(version: Version): Written {
        refuse(version.address.path)?.let { return Written(it) }
        if (version.noteId in bin) return Written(Status.OK)
        val note = notes[version.noteId]?.takeIf { it.version == version } ?: return Written(Status.CONFLICT)
        notes -= version.noteId
        bin[version.noteId] = note
        return Written(Status.OK)
    }

    override fun restore(version: Version): Written {
        val note = bin.remove(version.noteId) ?: return Written(Status.CONFLICT)
        val path = if (taken(note.path)) note.path.dropLast(3) + " 2.md" else note.path
        val values = note.properties.mapValues { (it.value as Property.Scalar).value }
        return put(version.noteId, path, values, note.inboxPreview)
    }

    override fun purge(version: Version): Written {
        bin -= version.noteId
        return Written(Status.OK)
    }

    override fun trash(visit: (Version, Long, KnowledgeNote?) -> Unit): Scan {
        refuse(BIN)?.let { return Scan(it) }
        bin.values.reversed().forEach { visit(it.version, 0, it) }
        return Scan(Status.OK)
    }

    /** Notes in memory have no editor of their own, so a test names those with unsaved text. */
    val drafted = mutableSetOf<String>()
    override fun drafts(): Set<String> = drafted.filterTo(mutableSetOf()) { it in notes }

    override fun thoughtDraft(): ThoughtDraft? {
        val draft = thought ?: return null
        val noteId = draft.noteId
        if (noteId != null && (noteId in notes || noteId in bin)) {
            if (refuse("thought.draft") == null) thought = null
            return null
        }
        return draft
    }

    override fun keepThoughtDraft(draft: ThoughtDraft?): Boolean {
        if (refuse("thought.draft") != null) return false
        thought = draft?.takeIf { it.text.isNotBlank() }
        return true
    }

    /** Optional full-text bodies for tests that exercise search ranking and snippets. */
    val bodies = mutableMapOf<String, String>()
    var bodiesIndexed = true
    var bodyIndexCalls = 0

    override fun matchBodies(terms: List<String>, partial: Map<String, List<String>>): BodyMatches {
        val total = notes.size
        val indexed = if (bodiesIndexed) total else minOf(total, bodies.size)
        if (terms.isEmpty()) return BodyMatches(emptySet(), indexed, total)
        val matched = mutableSetOf<String>()
        for ((id, body) in bodies) {
            if (id !in notes) continue
            val tokens = indexTokens(body)
            if (terms.all { term -> tokens.any { it.startsWith(term) } }) matched += id
        }
        for ((id, missing) in partial) {
            if (id in matched || id !in notes) continue
            val tokens = bodies[id]?.let(::indexTokens) ?: continue
            if (missing.all { m -> tokens.any { it.startsWith(m) || m in it } }) matched += id
        }
        return BodyMatches(matched, indexed, total)
    }

    override fun bodySnippets(noteIds: List<String>, terms: List<String>, phrase: String, isCurrent: () -> Boolean): Map<String, String> =
        buildMap {
            for (id in noteIds) {
                if (!isCurrent()) return emptyMap()
                val body = bodies[id] ?: continue
                extractSnippet(body, terms, phrase)?.let { put(id, it) }
            }
        }

    override fun indexBodies(watch: ((done: Int, total: Int) -> Boolean)?): Boolean {
        bodyIndexCalls++
        if (watch?.invoke(notes.size, notes.size) == false) return false
        bodiesIndexed = true
        return true
    }

    companion object {
        private const val NOON = 1_798_804_800L

        /** What refuse gets instead of a path when the trash is read. */
        const val BIN = "trash"
    }
}
