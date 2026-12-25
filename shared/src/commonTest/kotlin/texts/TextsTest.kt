package com.ifyou.axonory.texts

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.storage.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*
import kotlin.test.*

class TextsTest {
    @Test fun reportNamesTheFirstEntries() {
        assertEquals("", VaultResult(Status.OK).report)
        val skipped = (1..6).map { Problem("$it.md", Reason.FILE_UNREADABLE) }
        val renamed = listOf(Problem("а?.md", Reason.RENAMED, "а-.md"))
        val report = VaultResult(Status.OK, skipped = skipped, renamed = renamed).report
        assertTrue(report.startsWith("Пропущено: 6. 1.md · файл не читается; 2.md"))
        assertTrue(report.endsWith("5.md · файл не читается; … Имя изменено: 1. а?.md · сохранён как а-.md"))
    }

    private fun note(title: String, type: String? = null, project: String? = null, preview: String? = null) = KnowledgeNote(
        Version(checkNotNull(Paths.document("v", "а.md")), "id", "1"),
        listOfNotNull("title" to title, type?.let { "type" to it }, project?.let { "project" to it }).associate { it.first to Property.Scalar(it.second) },
        false, emptyList(), preview)

    @Test fun rowsShowTitlesAndNameFilesOnlyWhenItHelps() {
        val id = "Inbox-0f8fad5b-d9cb-469f-a165-70867728950e.md"
        val rows = fileRows(listOf(Item("План", true), Item("а.md", false, note = note("План", "task", "Дом")), Item("б.md", false, note = note("План")),
            Item("Чай.md", false, note = note("Чай", "project", "Чай")), Item(id, false, note = note("Мысль", preview = "Мысль")), Item(id, false), Item("демо.md", false)))
        assertEquals(listOf("План" to null, "План" to "а.md · Задача · Дом", "План" to "б.md · Заметка · без проекта", "Чай" to "Описание проекта",
            "Мысль" to "Inbox", "Без названия" to null, "демо" to null), rows.map { it.title to it.detail })
    }

    @Test fun countersAgreeWithTheirWords() {
        assertEquals(listOf("1 открытая задача · 1 заметка", "2 открытые задачи · 3 заметки", "11 открытых задач · 14 заметок", "21 открытая задача · 112 заметок", "Нет открытых задач · нет заметок"),
            listOf(1 to 1, 2 to 3, 11 to 14, 21 to 112, 0 to 0).map { (open, notes) -> Extent(open, notes).text })
    }

    @Test fun notesOfAProjectNameTheirFilesOnlyWhenItHelps() {
        val rows = looseRows(listOf(note("а"), note("План"), note("Чай"), note("Чай")))
        assertEquals(listOf("Корень", "а.md", "а.md", "а.md"), rows.map { it.detail })
        assertEquals(listOf(null, "а.md", "а.md", "а.md"), noteRows(rows.map { it.note }).map { it.detail })
        val decomposed = "Чаи\u0306.md"
        assertNull(fileRows(listOf(Item(decomposed, false, note = note("Чай", "project", "Чай")))).single().detail?.takeIf { ".md" in it })
        assertEquals("Лес / Кедр", folderTitle("Лес/Кедр"))
    }

    @Test fun everyReasonHasItsOwnWords() {
        assertEquals(Reason.entries.size, Reason.entries.map { Problem("a.md", it, "b.md").text }.toSet().size)
        assertEquals(OpenNotice.entries.size, OpenNotice.entries.map { it.text }.toSet().size)
        val document = checkNotNull(StoredDocument.open(object : Vault {
            override val identity = "A"
            override fun persist(id: DocumentId, data: String?) = false
            override fun replace(id: DocumentId, base: Note, text: String) = SaveResult.FAILED
            override fun createCopy(id: DocumentId, text: String, conflict: Boolean) = null
        }, Paths.document("A", "a.md")!!, "", null))
        fun message(reply: SaveReply, left: Boolean = false) = Outcome(document, reply, true, draftLeft = left).message
        assertEquals(SaveReply.entries.size, SaveReply.entries.map { message(it) }.toSet().size)
        assertEquals("Сохранено Не удалось удалить черновик.", message(SaveReply.SAVED, true))
    }

    @Test fun boardExplainsOnlyWhatIsNotConfirmed() {
        fun message(reply: BoardReply, problem: Problem? = null) = BoardResult(null, reply, Status.ACCESS, problem).message
        assertEquals("", message(BoardReply.DONE))
        assertEquals("Не подтверждено: a.md · путь занят. Список перечитан.", BoardResult(null, BoardReply.REFUSED,
            Status.CONFLICT, refusal = Problem("a.md", Reason.PATH_TAKEN)).message)
        // Names of the core and identifiers mean nothing to a person.
        for (reply in BoardReply.entries) assertFalse(Regex("ACCESS|UUID|ревизи").containsMatchIn(message(reply)))
        assertEquals("Списки не прочитаны. Нет доступа к файлам. Проверьте хранилище и повторите чтение.",
            message(BoardReply.UNREAD))
        assertEquals("Списки не прочитаны. a.md · файл удалён. Откройте эту заметку и выберите версию.",
            message(BoardReply.UNREAD, Problem("a.md", Reason.FILE_MISSING)))
    }

    @Test fun problemsNameTheFileToOpen() {
        val unread = listOf(Problem("Лес/б.md", Reason.BAD_TEXT), Problem("Нет", Reason.FOLDER_MISSING))
        val odd = note("План", "task", "Дом").let { it.copy(properties = it.properties + ("status" to Property.Scalar("куда-то"))) }
        val rows = Backlog(knowledgeIndex(listOf(odd)), null, unread).problems
        assertEquals(listOf("Лес/б.md", "Нет", "а.md"), rows.map { it.path })
        assertEquals(listOf("б", "Нет", "План"), rows.map { it.title })
        assertEquals(listOf(true, false, true), rows.map { it.opens })
        assertTrue(rows[0].text.startsWith("Не UTF-8") && "status" in rows[2].text)
    }

    @Test fun removalNamesWhatHasMoved() {
        val board = BoardResult(null, BoardReply.DONE, Status.OK)
        fun message(outcome: RemovalOutcome) = Removed(true, outcome, board).message
        val moved = Moved("Сад", 2)
        assertEquals("Перемещено в корзину.", message(RemovalOutcome.Deleted(null)))
        assertEquals("Перемещено в корзину. Карточек перенесено в «Сад»: 2.", message(RemovalOutcome.Deleted(moved)))
        assertEquals("Не удалено. Проверьте доступ к хранилищу и повторите. Карточек перенесено в «Сад»: 2.",
            message(RemovalOutcome.NotDeleted(null, moved)))
        assertEquals("Не удалено. a.md · есть несохранённый черновик",
            message(RemovalOutcome.NotDeleted(Problem("a.md", Reason.HAS_DRAFT), null)))
        assertEquals("Не восстановлено. Проверьте доступ к хранилищу.", message(RemovalOutcome.NotRestored(null, "")))
        assertEquals("Не восстановлено. Проверьте доступ к хранилищу и папку «Дом».",
            message(RemovalOutcome.NotRestored(null, "Дом")))
        assertEquals("Прежнее имя занято. Восстановлено как b.md", message(RemovalOutcome.Restored("b.md", true)))
    }
}
