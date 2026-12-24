package com.ifyou.axonory.vault

import kotlin.concurrent.Volatile

@ConsistentCopyVisibility
data class DocumentId internal constructor(val vault: String, val path: String) {
    val folder get() = path.substringBeforeLast('/', "")
    val name get() = path.substringAfterLast('/')
    val directoryKey get() = Paths.directoryKey(vault, folder)
    val draftName get() = name.encodeToByteArray().toHexString() + ".draft"
}

/** Unsupported marks links and special files, which an import skips and reports. */
class Item(val name: String, val directory: Boolean, val hasDraft: Boolean = false, val unsupported: Boolean = false)

object Paths {
    fun directoryKey(vault: String, folder: String) = "${vault.length}:$vault$folder"

    fun validName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            name.none { it.isISOControl() || it == '/' || it == '\\' } &&
            name.encodeToByteArray().decodeToString() == name

    fun validFolder(path: String) = path.isEmpty() || path.split('/').all(::validName)

    fun document(vault: String, path: String): DocumentId? {
        val name = path.substringAfterLast('/')
        if (vault.isBlank() || !validFolder(path) || !name.endsWith(".md", true) ||
            name.encodeToByteArray().size > 120) return null
        return DocumentId(vault, path)
    }

    fun child(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"
    fun parent(path: String) = path.substringBeforeLast('/', "")

    fun fromDraft(filename: String): String? = runCatching {
        if (!filename.endsWith(".draft")) return null
        filename.removeSuffix(".draft").hexToByteArray().decodeToString(throwOnInvalidSequence = true)
            .takeIf { validName(it) && it.endsWith(".md", true) }
    }.getOrNull()

    fun listing(entries: List<Item>, drafts: List<String>): List<Item>? {
        val names = entries.map { it.name.lowercase() }
        if (names.distinct().size != names.size) return null
        val files = entries.filter { validName(it.name) && (it.directory || it.name.endsWith(".md", true)) }
            .associateBy { it.name }.toMutableMap()
        for (name in drafts) {
            if (!validName(name) || !name.endsWith(".md", true) || files[name]?.directory == true) return null
            files[name] = Item(name, false, true)
        }
        if (files.keys.map { it.lowercase() }.distinct().size != files.size) return null
        return files.values.sortedWith(compareBy({ !it.directory }, { it.name }))
    }
}

interface Vault {
    val identity: String
    fun persist(id: DocumentId, data: String?): Boolean
    fun replace(id: DocumentId, base: Note, text: String): SaveResult
    /** Create exclusively and return the actual sibling name after verifying its contents. */
    fun createCopy(id: DocumentId, text: String, conflict: Boolean): String?
}

/** Removed means the note no longer exists and its editor must close.
 * Drafted is false when the submitted text exists only in the editor. */
class Outcome(
    val document: Document, val message: String, val success: Boolean,
    val status: Status = if (success) Status.OK else Status.FAILED, val removed: Boolean = false,
    val drafted: Boolean = true
)

/** Confined to a serial worker. A save returns a new session, never retargets queued edits. */
class Document private constructor(
    private val store: Vault?,
    val id: DocumentId,
    private var note: Note,
    val initial: String,
    val notice: String,
    conflict: Boolean = false,
    missing: Boolean = false,
) {
    private var binding: Binding? = null
    private var unconfirmed: String? = null
    val version get() = binding?.version

    internal constructor(
        binding: Binding, note: Note, initial: String, notice: String, conflict: Boolean, missing: Boolean = false
    ) : this(null, binding.version.address, note, initial, notice, conflict, missing) { this.binding = binding }

    /** The working file differs from the registered revision or from the draft's base. A rejected save may reveal it. */
    @Volatile var conflict = conflict
        private set
    /** The conflict is about a working file that no longer exists. */
    @Volatile var missing = missing
        private set
    /** A draft is stored. Without one a conflicting session shows the disk version. Read after the worker finished. */
    val hasDraft get() = binding?.data != null
    internal val registered get() = note.registered

    /** Read by the UI while the worker may advance the session. */
    @Volatile var body = note.body
        private set
    @Volatile var source = note.source
        private set

    // During a conflict the draft may hold the only copy of the registered text, so never drop it.
    private fun payload(value: String) =
        if (value == body && (!conflict || binding?.data == null)) null else note.checkpoint(value)

    fun checkpoint(value: String): Boolean {
        val bound = binding ?: return store!!.persist(id, payload(value))
        return bound.checkpoint(payload(value)) ||
            ((advance(bound) || diverge(bound)) && binding!!.checkpoint(payload(value)))
    }

    /** The file was edited outside and read again while this session was open. Its text continues as a conflict. */
    private fun diverge(bound: Binding): Boolean {
        if (bound.data != null) return false
        val version = bound.vault.superseded(bound.version) ?: return false
        binding = Binding(bound.vault, version, null)
        conflict = true
        return true
    }

    /** A save may publish the text and then fail. Recovery finishes it under a new revision; follow that revision. */
    private fun advance(bound: Binding): Boolean {
        val text = note.render(unconfirmed ?: return false)
        val fresh = bound.vault.published(bound.version, note, text, bound.data ?: return false).document ?: return false
        note = fresh.note
        body = note.body
        source = note.source
        binding = fresh.binding
        unconfirmed = null
        return true
    }

    fun save(value: String): Outcome {
        if (value == body) return Outcome(this, "Нет изменений", false)
        if (!checkpoint(value)) return Outcome(this, "Ошибка записи черновика. Оставьте редактор открытым.", false,
            drafted = false)
        if (value == body) return Outcome(Document(binding!!, note, body, "", false), "Сохранено", true)
        val text = note.render(value)
        binding?.let {
            val result = it.vault.update(it.version, note, text, requireNotNull(it.data))
            if (result.status != Status.OK) unconfirmed = value
            if (result.status == Status.CONFLICT) it.vault.disk(it.version)?.let { disk ->
                if (disk.text?.let(note::matches) != true) {
                    conflict = true
                    missing = disk.text == null
                }
            }
            return Outcome(result.document ?: this, when (result.status) {
                Status.OK -> "Сохранено"
                Status.CONFLICT -> if (conflict) "Конфликт. Черновик сохранён. Выберите, какую версию оставить."
                    else "Хранилище отклонило запись. Черновик сохранён."
                Status.ACCESS -> "Нет доступа. Проверьте права и повторите."
                Status.FAILED -> "Не удалось подтвердить запись. Откройте заметку заново."
            }, result.status == Status.OK, result.status)
        }
        val store = requireNotNull(store)
        val result = store.replace(id, note, text)
        val conflict = result == SaveResult.CONFLICT
        val target = when (result) {
            SaveResult.SAVED -> id
            SaveResult.FAILED -> return Outcome(this, "Ошибка записи или нет доступа. Черновик сохранён.", false)
            SaveResult.CONFLICT, SaveResult.COPY_ONLY -> {
                val name = store.createCopy(id, text, conflict)
                val copy = name?.takeIf(Paths::validName)?.let {
                    Paths.document(id.vault, Paths.child(id.folder, it))
                }
                if (copy == null || copy.path.equals(id.path, ignoreCase = true)) return Outcome(this,
                    (if (conflict) "Конфликт. " else "") + "Не удалось подтвердить копию. Черновик сохранён.", false)
                copy
            }
        }
        val saved = note.reopened(text)
        val status = when {
            conflict -> "Конфликт. Открыта отдельная копия."
            target != id -> "Сохранена отдельная копия, оригинал не изменён."
            else -> "Сохранено"
        }
        val cleanup = if (store.persist(id, null)) "" else " Не удалось удалить черновик."
        return Outcome(Document(store, target, saved, saved.body, ""), status + cleanup, true)
    }

    /** Drop the draft and register the bytes that are on disk now. */
    fun acceptDisk(): Outcome {
        val bound = binding ?: return Outcome(this, "Действие доступно только в рабочем хранилище.", false)
        val result = bound.vault.adopt(bound.version, bound.data)
        if (result.status != Status.OK) return Outcome(this, "Не удалось принять версию с диска. Повторите.", false, result.status)
        val document = result.document
            ?: return Outcome(this, "Файла на диске нет. Заметка убрана из хранилища.", true, removed = true)
        return Outcome(document, "Принята версия с диска", true)
    }

    /** Keep the edited text as a sibling note. Works even when this session can no longer write its draft. */
    fun saveCopy(value: String): Outcome {
        val kept = checkpoint(value)
        val bound = binding ?: return Outcome(this, "Действие доступно только в рабочем хранилище.", false)
        val copy = bound.vault.createCopy(id, note.render(value))
        val document = copy.document
            ?: return Outcome(this, "Не удалось создать копию. Скопируйте текст вручную.", false, copy.status,
                drafted = kept)
        val settled = if (kept) bound.vault.adopt(bound.version, bound.data) else null
        return Outcome(document, "Ваш текст сохранён отдельной заметкой." + when {
            settled?.status != Status.OK -> " Проверьте исходную заметку."
            settled.document == null -> " Исходного файла нет, запись о нём убрана."
            else -> " В исходной осталась версия с диска."
        }, true)
    }

    companion object {
        fun open(store: Vault, id: DocumentId, disk: String?, data: String?): Document? {
            if (id.vault != store.identity) return null
            val loaded = Recovery.open(disk, data) ?: return null
            if (loaded.damagedDraft) return null // preserve unreadable checkpoint
            val notice = when {
                loaded.conflict -> "Конфликт. Черновик восстановлен, правки сохранятся отдельно."
                loaded.recovered -> "Черновик восстановлен"
                data != null && !store.persist(id, null) -> "Не удалось удалить применённый черновик"
                else -> ""
            }
            return Document(store, id, loaded.note, loaded.draft, notice)
        }
    }
}
