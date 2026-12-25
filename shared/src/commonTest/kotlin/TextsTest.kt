package com.ifyou.axonory.texts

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

    @Test fun rowsShowTitlesAndNameFilesOnlyWhenItHelps() {
        val id = "Inbox-0f8fad5b-d9cb-469f-a165-70867728950e.md"
        val rows = fileRows(listOf(Item("План", true), Item("а.md", false, heading = "План"), Item("б.md", false, heading = "План"),
            Item("Чай.md", false, heading = "Чай"), Item(id, false, heading = "Мысль"), Item(id, false), Item("демо.md", false)))
        assertEquals(listOf("План" to null, "План" to "а.md", "План" to "б.md", "Чай" to null, "Мысль" to null,
            "Без названия" to null, "демо" to null), rows.map { it.title to it.detail })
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
        assertTrue("(ACCESS)" in message(BoardReply.REFUSED) && "UUID уже занят" in message(BoardReply.TAKEN))
        assertEquals("Бэклог недоступен (ACCESS). Проверьте файл, ревизию и черновик. Откройте бэклог снова.",
            message(BoardReply.UNREAD))
        assertEquals("Бэклог недоступен. a.md · файл удалён. Откройте эту заметку и выберите версию.",
            message(BoardReply.UNREAD, Problem("a.md", Reason.FILE_MISSING)))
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
