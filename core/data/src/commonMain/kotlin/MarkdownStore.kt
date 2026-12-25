package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.workflow.*

/** Notes of a vault as Markdown files with a YAML header. */
internal class MarkdownStore(private val vault: WorkingVault) : NoteStore {
    override val identity get() = vault.identity

    override fun scan(watch: ((Int, Int) -> Boolean)?, visit: (KnowledgeNote) -> Unit) = vault.scan(watch, visit).scan()
    override fun recall(visit: (KnowledgeNote) -> Unit) = vault.recall(visit)
    override fun update(visit: (KnowledgeNote) -> Unit, gone: (String) -> Unit) = vault.update(visit, gone).scan()
    override fun holds(version: Version) = vault.holds(version)

    override fun create(noteId: String, path: String, content: NewNote): Written {
        val text = markdown(content)
        if (parseHeader(text) == null) return Written(Status.FAILED)
        return vault.createCommitted(noteId, path, text).written(text)
    }

    private fun markdown(content: NewNote) = when (content) {
        is NewNote.Project -> "---\ntype: project\nproject: ${yamlString(content.name)}\n---\n# ${content.name}\n"
        is NewNote.Task -> "---\ntype: task\ntitle: ${yamlString(content.title)}\nproject: ${yamlString(content.project)}\n" +
            "status: open\npriority: ${content.priority.token}\n---\n# ${content.title}\n"
        is NewNote.Filed -> "---\ntype: note\ntitle: ${yamlString(content.title)}\nproject: ${yamlString(content.project)}\n" +
            "status: filed\n---\n# ${content.title}\n"
        is NewNote.Thought -> "---\ntype: note\nstatus: inbox\n---\n" + content.text
    }

    // Validate each scalar against the preceding patch, then publish the whole document once.
    override fun change(note: KnowledgeNote, fields: Map<NoteField, String>): Written {
        var patched: String? = null
        val result = vault.replaceCommitted(note.version) { source -> patch(source, note, fields).also { patched = it } }
        return result.written(patched)
    }

    override fun accepts(note: KnowledgeNote, fields: Map<NoteField, String>) =
        vault.disk(note.version)?.text?.let { patch(it, note, fields) }.let { it != null && it.encodeToByteArray().size <= NOTE_LIMIT }

    private fun patch(source: String, note: KnowledgeNote, fields: Map<NoteField, String>): String? {
        val header = parseHeader(source)?.takeIf { it.values == note.properties } ?: return null
        var text = source
        for ((field, target) in fields) {
            val current = if (text === source) header else parseHeader(text) ?: return null
            text = current.patch(text, field.key, target) ?: return null
        }
        return text
    }

    override fun move(version: Version, path: String) =
        vault.rename(version, path).let { it.written(it.session?.registered) }
    override fun delete(version: Version) = vault.delete(version).written()
    override fun restore(version: Version) = vault.restore(version).let { it.written(it.session?.registered) }
    override fun purge(version: Version) = vault.purge(version).written()

    override fun trash(visit: (Version, Long, KnowledgeNote?) -> Unit) = vault.trash(visit).scan()

    private fun VaultResult.scan() = Scan(status, problem, skipped)
    private fun VaultResult.written(text: String? = null): Written {
        val saved = document?.version
        return Written(status, if (saved == null || text == null) null else describe(saved, text), problem)
    }
}
