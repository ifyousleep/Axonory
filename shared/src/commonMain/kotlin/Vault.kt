package com.ifyou.axonory.vault

@ConsistentCopyVisibility
data class DocumentId internal constructor(val vault: String, val path: String) {
    val folder get() = path.substringBeforeLast('/', "")
    val name get() = path.substringAfterLast('/')
    val directoryKey get() = Paths.directoryKey(vault, folder)
    val draftName get() = name.encodeToByteArray().toHexString() + ".draft"
}

class Item(val name: String, val directory: Boolean, val hasDraft: Boolean = false)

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

class Outcome(val document: Document, val message: String, val success: Boolean, val status: Status = if (success) Status.OK else Status.FAILED)

/** Confined to a serial worker. A save returns a new session, never retargets queued edits. */
class Document private constructor(
    private val store: Vault?,
    val id: DocumentId,
    private val note: Note,
    val initial: String,
    val notice: String,
) {
    private var binding: Binding? = null
    val version get() = binding?.version

    internal constructor(binding: Binding, note: Note, initial: String, notice: String) :
        this(null, binding.version.address, note, initial, notice) { this.binding = binding }

    val body = note.body

    fun checkpoint(value: String): Boolean {
        val data = if (body == value) null else note.checkpoint(value)
        return binding?.checkpoint(data) ?: store!!.persist(id, data)
    }

    fun save(value: String): Outcome {
        if (value == body) return Outcome(this, "Нет изменений", false)
        if (!checkpoint(value)) return Outcome(this, "Ошибка записи черновика. Оставьте редактор открытым.", false)
        val text = note.render(value)
        binding?.let {
            val result = it.vault.update(it.version, note, text, requireNotNull(it.data))
            return Outcome(result.document ?: this, when (result.status) {
                Status.OK -> "Сохранено"
                Status.CONFLICT -> "Конфликт. Черновик сохранён. Проверьте рабочий файл."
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
        val saved = Note(text)
        val status = when {
            conflict -> "Конфликт. Открыта отдельная копия."
            target != id -> "Сохранена отдельная копия, оригинал не изменён."
            else -> "Сохранено"
        }
        val cleanup = if (store.persist(id, null)) "" else " Не удалось удалить черновик."
        return Outcome(Document(store, target, saved, saved.body, ""), status + cleanup, true)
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
