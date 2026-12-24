package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.*
import com.ifyou.axonory.vault.*

/** Plain files without identity and history, such as the bundled notes. */
interface Vault {
    val identity: String
    fun persist(id: DocumentId, data: String?): Boolean
    fun replace(id: DocumentId, base: Note, text: String): SaveResult
    /** Create exclusively and return the actual sibling name after verifying its contents. */
    fun createCopy(id: DocumentId, text: String, conflict: Boolean): String?
}

/** A note of such files. A conflict never replaces the file, the text goes to a copy beside it. */
class StoredDocument private constructor(
    private val store: Vault, override val id: DocumentId, private val note: Note,
    override val initial: String, override val notice: String
) : Document {
    override val version get() = null
    override val body = note.body
    override val source = note.source
    override val conflict get() = false
    override val missing get() = false
    override val hasDraft get() = false

    override fun describe() = null

    override fun checkpoint(value: String) = store.persist(id, if (value == body) null else note.checkpoint(value))

    override fun save(value: String): Outcome {
        if (value == body) return Outcome(this, "Нет изменений", false)
        if (!checkpoint(value)) return Outcome(this, "Ошибка записи черновика. Оставьте редактор открытым.", false,
            drafted = false)
        val text = note.render(value)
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
        return Outcome(StoredDocument(store, target, saved, saved.body, ""), status + cleanup, true)
    }

    override fun acceptDisk() = Outcome(this, "Действие доступно только в рабочем хранилище.", false)
    override fun saveCopy(value: String): Outcome {
        checkpoint(value)
        return acceptDisk()
    }

    companion object {
        fun open(store: Vault, id: DocumentId, disk: String?, data: String?): StoredDocument? {
            if (id.vault != store.identity) return null
            val loaded = Recovery.open(disk, data) ?: return null
            if (loaded.damagedDraft) return null // preserve unreadable checkpoint
            val notice = when {
                loaded.conflict -> "Конфликт. Черновик восстановлен, правки сохранятся отдельно."
                loaded.recovered -> "Черновик восстановлен"
                data != null && !store.persist(id, null) -> "Не удалось удалить применённый черновик"
                else -> ""
            }
            return StoredDocument(store, id, loaded.note, loaded.draft, notice)
        }
    }
}
