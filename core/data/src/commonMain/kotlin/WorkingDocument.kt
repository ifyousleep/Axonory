package com.ifyou.axonory.storage

import com.ifyou.axonory.notes.*
import com.ifyou.axonory.vault.*
import kotlin.concurrent.Volatile

/** A note of a working vault, tied to the revision it was read from. */
internal class WorkingDocument(
    private var binding: Binding, private var note: Note, override val initial: String, override val notice: String,
    conflict: Boolean, missing: Boolean = false
) : Document {
    override val id = binding.version.address
    override val version get() = binding.version
    private var unconfirmed: String? = null

    @Volatile override var conflict = conflict
        private set
    @Volatile override var missing = missing
        private set
    override val hasDraft get() = binding.data != null
    val registered get() = note.registered

    @Volatile override var body = note.body
        private set
    @Volatile override var source = note.source
        private set

    override fun describe() = if (conflict) null else describe(version, registered)

    // During a conflict the draft may hold the only copy of the registered text, so never drop it.
    private fun payload(value: String) =
        if (value == body && (!conflict || binding.data == null)) null else note.checkpoint(value)

    override fun checkpoint(value: String): Boolean {
        val bound = binding
        return bound.checkpoint(payload(value)) ||
            ((advance(bound) || diverge(bound)) && binding.checkpoint(payload(value)))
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
        val fresh = bound.vault.published(bound.version, note, text, bound.data ?: return false).session ?: return false
        note = fresh.note
        body = note.body
        source = note.source
        binding = fresh.binding
        unconfirmed = null
        return true
    }

    override fun save(value: String): Outcome {
        if (value == body) return Outcome(this, "Нет изменений", false)
        if (!checkpoint(value)) return Outcome(this, "Ошибка записи черновика. Оставьте редактор открытым.", false,
            drafted = false)
        // The way there may have finished an earlier save of the same text.
        if (value == body) return Outcome(WorkingDocument(binding, note, body, "", false), "Сохранено", true)
        val text = note.render(value)
        val result = binding.vault.update(binding.version, note, text, requireNotNull(binding.data))
        if (result.status != Status.OK) unconfirmed = value
        if (result.status == Status.CONFLICT) binding.vault.disk(binding.version)?.let { disk ->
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

    override fun acceptDisk(): Outcome {
        val result = binding.vault.adopt(binding.version, binding.data)
        if (result.status != Status.OK) return Outcome(this, "Не удалось принять версию с диска. Повторите.", false, result.status)
        val document = result.document
            ?: return Outcome(this, "Файла на диске нет. Заметка убрана из хранилища.", true, removed = true)
        return Outcome(document, "Принята версия с диска", true)
    }

    override fun saveCopy(value: String): Outcome {
        val kept = checkpoint(value)
        val copy = binding.vault.createCopy(id, note.render(value))
        val document = copy.document
            ?: return Outcome(this, "Не удалось создать копию. Скопируйте текст вручную.", false, copy.status,
                drafted = kept)
        val settled = if (kept) binding.vault.adopt(binding.version, binding.data) else null
        return Outcome(document, "Ваш текст сохранён отдельной заметкой." + when {
            settled?.status != Status.OK -> " Проверьте исходную заметку."
            settled.document == null -> " Исходного файла нет, запись о нём убрана."
            else -> " В исходной осталась версия с диска."
        }, true)
    }
}

/** Every document of a working vault is one of these. */
internal val VaultResult.session get() = document as WorkingDocument?

internal class Binding(val vault: WorkingVault, val version: Version, var data: String?) {
    fun checkpoint(value: String?): Boolean {
        if (!vault.checkpoint(version, data, value)) return false
        data = value
        return true
    }
}
