package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.search.BodyMatches
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.NewNote
import com.ifyou.axonory.workflow.NoteField
import com.ifyou.axonory.workflow.NoteStore
import com.ifyou.axonory.workflow.Scan
import com.ifyou.axonory.workflow.ThoughtDraft
import com.ifyou.axonory.workflow.Written
import kotlin.time.Instant

/** Notes of a vault as Markdown files with a YAML header. */
internal class MarkdownStore(
    override val identity: String,
    private val revisions: Revisions,
    private val scanner: Scanner,
    private val trash: Trash,
    private val catalog: Catalog,
) : NoteStore {

    override fun scan(watch: ((Int, Int) -> Boolean)?, visit: (KnowledgeNote) -> Unit) = scanner.scan(watch, visit).scan()
    override fun recall(visit: (KnowledgeNote) -> Unit) = scanner.recall(visit)
    override fun update(visit: (KnowledgeNote) -> Unit, gone: (String) -> Unit) = scanner.update(visit, gone).scan()
    override fun holds(version: Version) = revisions.holds(version)

    override fun create(noteId: String, path: String, content: NewNote): Written {
        val text = datedMarkdown(null, markdown(content), revisions.now)
        if (parseHeader(text) == null) return Written(Status.FAILED)
        return revisions.create(noteId, path, text).written(text)
    }

    private fun markdown(content: NewNote) = when (content) {
        is NewNote.Project -> """
            ---
            type: project
            project: ${yamlString(content.name)}
            ---
            # ${content.name}
        """.trimIndent() + "\n"

        is NewNote.Task -> buildString {
            appendLine("---")
            appendLine("type: task")
            appendLine("title: ${yamlString(content.title)}")
            appendLine("project: ${yamlString(content.project)}")
            appendLine("status: open")
            content.priority?.let { appendLine("priority: ${it.token}") }
            appendLine("---")
            appendLine("# ${content.title}")
        }

        is NewNote.Filed -> """
            ---
            type: note
            title: ${yamlString(content.title)}
            project: ${yamlString(content.project)}
            status: filed
            ---
            # ${content.title}
        """.trimIndent() + "\n"

        is NewNote.Thought -> """
            ---
            type: note
            status: inbox
            ---
        """.trimIndent() + "\n" + content.text
    }

    // Validate each scalar against the preceding patch, then publish the whole document once.
    override fun change(note: KnowledgeNote, fields: Map<NoteField, String?>): Written {
        var patched: String? = null
        val ranks = fields.keys.singleOrNull() == NoteField.PRIORITY && NoteField.PRIORITY.key !in note.properties
        val former = if (ranks) revisions.previous(note.version).text else null
        val result = revisions.replace(note.version) { source -> change(source, note, fields, former, revisions.now).also { patched = it } }
        return result.written(patched)
    }

    override fun accepts(note: KnowledgeNote, fields: Map<NoteField, String?>) = // Every time takes as much room as any other.
        revisions.disk(note.version)?.text?.let { change(it, note, fields, null) { Instant.fromEpochSeconds(0) } }
            .let { it != null && it.encodeToByteArray().size <= NOTE_LIMIT }

    private fun change(
        source: String,
        note: KnowledgeNote,
        fields: Map<NoteField, String?>,
        former: String?,
        now: () -> Instant,
    ): String? {
        if (parseHeader(source)?.values != note.properties) return null
        val rank = fields[NoteField.PRIORITY]
        if (former != null && rank != null) ranked(source, note, former, rank, now)?.let { return it }
        return patch(source, fields)?.let { datedMarkdown(source, it, now) }
    }

    /** The same order every time, so that a change can be told from its result. */
    private fun patch(source: String, fields: Map<NoteField, String?>): String? {
        var text = source
        for (field in NoteField.entries) {
            if (field !in fields) continue
            val target = fields[field]
            val current = parseHeader(text) ?: return null
            text = when (target) {
                null -> current.drop(text, field.key)
                (current.values[field.key] as? Property.Scalar)?.value -> text
                else -> current.patch(text, field.key, target)
            } ?: return null
        }
        return text
    }

    /** When the last change did nothing but take the priority away, its line comes back in its place, with the comment.
     * Null when anything else has changed since. */
    private fun ranked(source: String, note: KnowledgeNote, former: String, priority: String, now: () -> Instant): String? {
        val header = parseHeader(former) ?: return null
        val dropped = header.drop(former, NoteField.PRIORITY.key)?.takeIf { datedAs(former, it, source) } ?: return null
        val same = describe(note.version, former).priority?.token == priority
        val text = if (same) former else header.patch(former, NoteField.PRIORITY.key, priority) ?: return null
        return datedMarkdown(dropped, text, now)
    }

    override fun move(version: Version, path: String) = revisions.rename(version, path).let { it.written(it.session?.registered) }
    override fun vacant(version: Version, path: String) = revisions.vacant(version, path).written()

    override fun relink(note: KnowledgeNote, targets: Map<Int, String>): Written {
        var text: String? = null
        val result = revisions.replace(note.version) { source -> retargeted(source, note, targets).also { text = it } }
        return result.written(text)
    }

    override fun attachments() = catalog.attachments()
    override fun folders() = scanner.folders ?: catalog.folders()

    override fun unfile(version: Version, path: String): Written {
        var text: String? = null
        val result = revisions.takeBack(version, path) { now, previous ->
            text = previous
            describe(version, previous).inboxPreview != null && filed(now, previous)
        }
        return result.written(text)
    }

    /** Whether filing the previous text with these properties, and nothing else, has made the present one. */
    private fun filed(now: String, previous: String): Boolean {
        val after = parseHeader(now)?.values ?: return false
        val fields = NoteField.entries.associateWith { (after[it.key] as? Property.Scalar)?.value }.filterValues { it != null }
        return patch(previous, fields)?.let { datedAs(previous, it, now) } == true
    }

    override fun delete(version: Version) = trash.delete(version).written()
    override fun restore(version: Version) = trash.restore(version).let { it.written(it.session?.registered) }
    override fun purge(version: Version) = trash.purge(version).written()

    override fun trash(visit: (Version, Long, KnowledgeNote?) -> Unit) = trash.list(visit).scan()

    override fun drafts() = scanner.drafts()

    override fun thoughtDraft(): ThoughtDraft? = revisions.thoughtDraft()

    override fun keepThoughtDraft(draft: ThoughtDraft?): Boolean = revisions.keepThoughtDraft(draft)

    override fun matchBodies(terms: List<String>, partial: Map<String, List<String>>): BodyMatches = scanner.matchBodies(terms, partial)

    override fun bodySnippets(noteIds: List<String>, terms: List<String>, phrase: String, isCurrent: () -> Boolean): Map<String, String> =
        scanner.bodySnippets(noteIds, terms, phrase, isCurrent)

    override fun indexBodies(watch: ((done: Int, total: Int) -> Boolean)?): Boolean = scanner.indexBodies(watch)

    private fun VaultResult.scan() = Scan(status, problem, skipped)
    private fun VaultResult.written(text: String? = null): Written {
        val saved = document?.version
        return Written(status, if (saved == null || text == null) null else describe(saved, text), problem)
    }
}
