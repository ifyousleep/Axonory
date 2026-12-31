package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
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

/** Notes of a vault as Markdown files with a YAML header. */
private val NOTE_FIELD_KEYS = NoteField.entries.map { it.key }.toSet()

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
        val text = markdown(content)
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
        val ranks = fields[NoteField.PRIORITY] != null && NoteField.PRIORITY.key !in note.properties
        val former = if (ranks) revisions.previous(note.version).text else null
        val result = revisions.replace(note.version) { source -> patch(source, note, fields, former).also { patched = it } }
        return result.written(patched)
    }

    override fun accepts(note: KnowledgeNote, fields: Map<NoteField, String?>) =
        revisions.disk(note.version)?.text?.let { patch(it, note, fields) }.let { it != null && it.encodeToByteArray().size <= NOTE_LIMIT }

    private fun patch(source: String, note: KnowledgeNote, fields: Map<NoteField, String?>, former: String? = null): String? {
        val header = parseHeader(source)?.takeIf { it.values == note.properties } ?: return null
        var text = source
        for ((field, target) in fields) {
            val current = if (text == source) header else parseHeader(text) ?: return null
            text = when {
                target == null -> current.drop(text, field.key)

                field == NoteField.PRIORITY && former != null -> ranked(text, note, former, target)
                    ?: current.patch(text, field.key, target)

                else -> current.patch(text, field.key, target)
            } ?: return null
        }
        return text
    }

    /** When the last change did nothing but take the priority away, its line comes back in its place, with the comment.
     * Null when anything else has changed since. */
    private fun ranked(text: String, note: KnowledgeNote, former: String, priority: String): String? {
        val header = parseHeader(former)?.takeIf { it.drop(former, NoteField.PRIORITY.key) == text } ?: return null
        val same = describe(note.version, former).priority?.token == priority
        return if (same) former else header.patch(former, NoteField.PRIORITY.key, priority)
    }

    override fun move(version: Version, path: String) = revisions.rename(version, path).let { it.written(it.session?.registered) }
    override fun vacant(version: Version, path: String) = revisions.vacant(version, path).written()

    override fun relink(note: KnowledgeNote, targets: Map<Int, String>): Written {
        var text: String? = null
        val result = revisions.replace(note.version) { source -> retargeted(source, note, targets).also { text = it } }
        return result.written(text)
    }

    override fun attachments() = catalog.attachments()

    override fun unfile(version: Version, path: String): Written {
        var text: String? = null
        val result = revisions.takeBack(version, path) { now, previous ->
            text = previous
            describe(version, previous).inboxPreview != null && sameBesidesFields(now, previous)
        }
        return result.written(text)
    }

    private fun sameBesidesFields(now: String, previous: String): Boolean {
        val after = parseHeader(now) ?: return false
        val before = parseHeader(previous) ?: return false
        val fields = NOTE_FIELD_KEYS
        return after.values - fields == before.values - fields && now.substring(after.body) == previous.substring(before.body)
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
