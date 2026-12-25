package com.ifyou.axonory.ui

import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.notes.Phase
import com.ifyou.axonory.window.*

/** The writer and the text of the open note as the shared stores see them. */
internal class WindowDesk(private val writer: Writer) : Desk {
    lateinit var notes: NoteController
    /** What to say when a vault does not open. It depends on the way into it. */
    var entering = ""

    override val busy get() = writer.busy
    override val document get() = writer.document
    override val locked get() = writer.document != null && writer.status.run { phase != Phase.SAVED || trouble != null }
    override var message by writer::message
    override fun text() = writer.draft.text

    override fun show(page: Page?, kept: Boolean) = notes.show(page, kept)
    /** Nothing is typed while the lists are read, so the draft that was written before has the text of the screen. */
    override fun refresh(page: Page) = notes.show(page, kept = true)

    override fun step(attempt: Attempt, work: () -> Then, failed: () -> Unit) = writer.perform(words(attempt), {
        val then = work()
        then.cause?.let { throw it }
        then
    }, failed) { it.show() }
    /** A thought has a screen of its own here, so nothing is typed beside it. */
    override fun beside(attempt: Attempt, work: () -> Then, failed: () -> Unit) = step(attempt, work, failed)
    /** A failure is not worth a word, nobody has asked for this reading. */
    override fun aside(work: () -> Then) = writer.aside { work().let { if (it.cause == null) it.show else ({}) } }

    override fun next(step: () -> Unit) {
        if (!writer.busy) step()
    }
    override fun whenIdle(work: Idle?) = writer.whenIdle(work?.let {
        {
            it.prepare();
            { go -> it.read(object : Go { override fun on() = go() })?.show }
        }
    })
    override fun post(change: () -> Unit) = writer.show(change)

    private fun words(attempt: Attempt) = when (attempt) {
        Attempt.ASK_DELETE -> "Не удалось проверить, что затронет удаление."
        Attempt.DELETE -> "Удаление не подтверждено. Проверьте список и корзину."
        Attempt.READ_TRASH -> "Корзина не прочитана."
        Attempt.CHANGE_TRASH -> "Действие не подтверждено. Откройте корзину заново."
        Attempt.OPEN_FOLDER -> "Папка недоступна. Повторите выбор."
        Attempt.OPEN_NOTE -> "Заметка не открылась. Проверьте доступ, UTF-8 и черновик. Имя до 120 байт."
        Attempt.OPEN_FILE -> "Файл не открылся. Проверьте его в списке."
        Attempt.OPEN_CARD -> "Карточка не открылась."
        Attempt.OPEN_PROJECT -> "Не удалось обновить проект. Проверьте файлы и повторите чтение."
        Attempt.OPEN_LOOSE -> "Список не прочитан. Повторите."
        Attempt.READ_LISTS -> "Списки не прочитаны. Повторите чтение."
        Attempt.CHANGE -> UNCONFIRMED
        Attempt.ASSIGN -> "Проект не подтверждён. Проверьте файл перед повтором."
        Attempt.CREATE -> "Создание не подтверждено. Проверьте список файлов перед повтором."
        Attempt.RENAME -> "Новое имя не подтверждено. Проверьте список файлов перед повтором."
        Attempt.CAPTURE -> "Запись не подтверждена"
        Attempt.ENTER -> entering
    }
}
