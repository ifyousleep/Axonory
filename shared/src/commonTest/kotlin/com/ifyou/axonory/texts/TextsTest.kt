package com.ifyou.axonory.texts

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.storage.Note
import com.ifyou.axonory.storage.SaveResult
import com.ifyou.axonory.storage.StoredDocument
import com.ifyou.axonory.storage.Vault
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardReply
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.Extent
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.Removed
import com.ifyou.axonory.workflow.Moved
import com.ifyou.axonory.workflow.RemovalOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextsTest {
    @Test fun unsupportedLinksAreNotVaultErrors() {
        assertEquals("unsupported link", EnglishTextBundle.linkSign(LinkState.EXTERNAL))
        assertEquals("неподдерживаемая ссылка", RussianTextBundle.linkSign(LinkState.EXTERNAL))
    }

    @Test fun reportNamesTheFirstEntries() {
        assertEquals("", VaultResult(Status.OK).report)
        val skipped = (1..6).map { Problem("$it.md", Reason.FILE_UNREADABLE) }
        val renamed = listOf(Problem("а?.md", Reason.RENAMED, "а-.md"))
        val report = VaultResult(Status.OK, skipped = skipped, renamed = renamed).report
        assertTrue(report.startsWith("Skipped: 6. 1.md · file unreadable; 2.md"))
        assertTrue(report.endsWith("5.md · file unreadable; … Renamed: 1. а?.md · saved as а-.md"))
    }

    private fun note(title: String, type: String? = null, project: String? = null, preview: String? = null) = KnowledgeNote(
        Version(checkNotNull(Paths.document("v", "а.md")), "id", "1"),
        listOfNotNull("title" to title, type?.let { "type" to it }, project?.let { "project" to it }).associate {
            it.first to
                Property.Scalar(it.second)
        },
        false,
        emptyList(),
        preview,
    )

    @Test fun rowsShowTitlesAndNameFilesOnlyWhenItHelps() {
        val id = "Inbox-0f8fad5b-d9cb-469f-a165-70867728950e.md"
        val rows =
            fileRows(
                listOf(
                    Item("План", true),
                    Item("а.md", false, note = note("План", "task", "Дом")),
                    Item("б.md", false, note = note("План")),
                    Item("Чай.md", false, note = note("Чай", "project", "Чай")),
                    Item(id, false, note = note("Мысль", preview = "Мысль")),
                    Item(id, false),
                    Item("демо.md", false),
                ),
            )
        assertEquals(
            listOf(
                "План" to null,
                "План" to "а.md · Task · Дом",
                "План" to "б.md · Note · no project",
                "Чай" to "Project description",
                "Мысль" to "Inbox",
                "Untitled" to null,
                "демо" to null,
            ),
            rows.map { it.title to it.detail },
        )
    }

    @Test fun countersAgreeWithTheirWords() {
        assertEquals(
            listOf(
                "1 open task · 1 note",
                "2 open tasks · 3 notes",
                "11 open tasks · 14 notes",
                "21 open tasks · 112 notes",
                "No open tasks · no notes",
            ),
            listOf(1 to 1, 2 to 3, 11 to 14, 21 to 112, 0 to 0).map { (open, notes) -> Extent(open, notes).text },
        )
    }

    @Test fun notesOfAProjectNameTheirFilesOnlyWhenItHelps() {
        val rows = looseRows(listOf(note("а"), note("План"), note("Чай"), note("Чай")))
        assertEquals(listOf("Root", "а.md", "а.md", "а.md"), rows.map { it.detail })
        assertEquals(listOf(null, "а.md", "а.md", "а.md"), noteRows(rows.map { it.note }).map { it.detail })
        val decomposed = "Чаи\u0306.md"
        assertNull(fileRows(listOf(Item(decomposed, false, note = note("Чай", "project", "Чай")))).single().detail?.takeIf { ".md" in it })
        assertEquals("Лес / Кедр", folderTitle("Лес/Кедр"))
    }

    @Test fun everyReasonHasItsOwnWords() {
        assertEquals(Reason.entries.size, Reason.entries.map { Problem("a.md", it, "b.md").text }.toSet().size)
        assertEquals(OpenNotice.entries.size, OpenNotice.entries.map { it.text }.toSet().size)
        val document = checkNotNull(
            StoredDocument.open(
                object : Vault {
                    override val identity = "A"
                    override fun persist(id: DocumentId, data: String?) = false
                    override fun replace(id: DocumentId, base: Note, text: String) = SaveResult.FAILED
                    override fun createCopy(id: DocumentId, text: String, conflict: Boolean) = null
                },
                Paths.document("A", "a.md")!!,
                "",
                null,
            ),
        )
        fun message(reply: SaveReply, left: Boolean = false) = Outcome(document, reply, true, draftLeft = left).message
        assertEquals(SaveReply.entries.size, SaveReply.entries.map { message(it) }.toSet().size)
        assertEquals("Saved. Could not delete draft.", message(SaveReply.SAVED, true))
        assertEquals("renamed", Problem("a.md", Reason.RENAMED, null).text.substringAfter(" · "))
    }

    @Test fun boardExplainsOnlyWhatIsNotConfirmed() {
        fun message(reply: BoardReply, problem: Problem? = null) = BoardResult(null, reply, Status.ACCESS, problem).message
        assertEquals("", message(BoardReply.DONE))
        assertEquals(
            "Not confirmed: a.md · path already taken. List reloaded.",
            BoardResult(
                null,
                BoardReply.REFUSED,
                Status.CONFLICT,
                refusal = Problem("a.md", Reason.PATH_TAKEN),
            ).message,
        )
        // Names of the core and identifiers mean nothing to a person.
        for (reply in BoardReply.entries) assertFalse(Regex("ACCESS|UUID|revision").containsMatchIn(message(reply)))
        assertEquals(
            "Could not read lists. Access to files denied. Check the vault and retry.",
            message(BoardReply.UNREAD),
        )
        assertEquals(
            "Could not read lists. a.md · file deleted. Open this note and choose a version.",
            message(BoardReply.UNREAD, Problem("a.md", Reason.FILE_MISSING)),
        )
    }

    @Test fun aFlatListTellsTheFolderAsTheProjectSeesIt() {
        fun at(path: String, title: String) = KnowledgeNote(
            Version(checkNotNull(Paths.document("v", path)), path, "1"),
            mapOf("title" to Property.Scalar(title)),
            false,
            emptyList(),
        )
        val notes = listOf(at("Лес/а.md", "а"), at("Лес/Дизайн/Цвета/б.md", "б"), at("Лесопилка/в.md", "в"), at("г.md", "г"))
        assertEquals(listOf(null, "Дизайн / Цвета", "Лесопилка", "Root"), projectRows(notes, "Лес").map { it.detail })
        // One folder for all of them tells nothing, but a name that the title does not tell stays.
        assertEquals(listOf(null, "б.md"), projectRows(listOf(at("Лес/а.md", "а"), at("Лес/б.md", "План")), null).map { it.detail })
    }

    @Test fun undoTellsWhatHasBecomeOfTheEntry() {
        val board = Backlog(knowledgeIndex(emptyList()), null, emptyList())
        fun message(again: Boolean, refusal: Problem? = null, lists: Backlog? = board) =
            unreturnedText(BoardResult(lists, BoardReply.REFUSED, Status.CONFLICT, refusal = refusal), again)
        assertEquals("Entry is back in Inbox", returnedText(null))
        assertTrue("\"Чай.md\"" in returnedText("Чай.md"))
        assertEquals(
            "Triage not undone: a.md · path already taken. The entry has not been moved to Inbox.",
            message(true, Problem("a.md", Reason.PATH_TAKEN)),
        )
        assertTrue("since" in message(false))
        assertTrue("written" in message(true))
        assertTrue("lists could not be read" in message(true, lists = null))
        assertTrue("since" in message(false, lists = null))
    }

    @Test fun problemsNameTheFileToOpen() {
        val unread = listOf(Problem("Лес/б.md", Reason.BAD_TEXT), Problem("Нет", Reason.FOLDER_MISSING))
        val odd = note("План", "task", "Дом").let { it.copy(properties = it.properties + ("status" to Property.Scalar("куда-то"))) }
        val rows = Backlog(knowledgeIndex(listOf(odd)), null, unread).problems
        assertEquals(listOf("Лес/б.md", "Нет", "а.md"), rows.map { it.path })
        assertEquals(listOf("б", "Нет", "План"), rows.map { it.title })
        assertEquals(listOf(true, false, true), rows.map { it.opens })
        assertTrue(rows[0].text.startsWith("Not UTF-8") && "status" in rows[2].text)
    }

    @Test fun removalNamesWhatHasMoved() {
        val board = BoardResult(null, BoardReply.DONE, Status.OK)
        fun message(outcome: RemovalOutcome) = Removed(true, outcome, board).message
        val moved = Moved("Сад", 2)
        assertEquals("Moved to trash.", message(RemovalOutcome.Deleted(null)))
        assertEquals("Moved to trash. Cards moved to \"Сад\": 2.", message(RemovalOutcome.Deleted(moved)))
        assertEquals(
            "Not deleted. Check access to the vault and retry. Cards moved to \"Сад\": 2.",
            message(RemovalOutcome.NotDeleted(null, moved)),
        )
        assertEquals(
            "Not deleted. a.md · unsaved draft present",
            message(RemovalOutcome.NotDeleted(Problem("a.md", Reason.HAS_DRAFT), null)),
        )
        assertEquals(
            "Not deleted. a.md · unsaved draft present. Cards moved to \"Сад\": 2.",
            message(RemovalOutcome.NotDeleted(Problem("a.md", Reason.HAS_DRAFT), moved)),
        )
        assertEquals("Not restored. Check access to the vault.", message(RemovalOutcome.NotRestored(null, "")))
        assertEquals(
            "Not restored. Check access to the vault and folder \"Дом\".",
            message(RemovalOutcome.NotRestored(null, "Дом")),
        )
        assertEquals("Previous name was taken. Restored as b.md", message(RemovalOutcome.Restored("b.md", true)))
    }

    @Test fun switchesBetweenEnglishAndRussianBundles() {
        try {
            AxonoryTexts.useLanguage("run")
            assertEquals("Untitled", UNTITLED)
            AxonoryTexts.useLanguage("ru-RU")
            assertEquals("Без названия", UNTITLED)
            assertEquals("Корень", folderTitle(""))
            assertEquals("1 открытая задача · 1 заметка", Extent(1, 1).text)
            assertEquals("2 открытые задачи · 3 заметки", Extent(2, 3).text)
            assertEquals("5 открытых задач · 12 заметок", Extent(5, 12).text)
            assertEquals("Нет открытых задач · нет заметок", Extent(0, 0).text)
            assertEquals("Черновик восстановлен", OpenNotice.DRAFT_RESTORED.text)
            assertEquals("Удалено навсегда", Removed(true, RemovalOutcome.Purged, BoardResult(null, BoardReply.DONE, Status.OK)).message)
            assertEquals("переименовано", Problem("a.md", Reason.RENAMED, null).text.substringAfter(" · "))
            for (flaw in com.ifyou.axonory.knowledge.TitleFlaw.entries) assertTrue(flaw.text.isNotBlank())
            for (flaw in com.ifyou.axonory.forms.PathFlaw.entries) assertTrue(flaw.text.isNotBlank())
            for (flaw in com.ifyou.axonory.forms.FolderFlaw.entries) assertTrue(flaw.text.isNotBlank())
            for (reason in Reason.entries) assertTrue(Problem("a.md", reason, "b.md").text.isNotBlank())
            for (reply in SaveReply.entries) assertTrue(AxonoryTexts.current.saveReply(reply).isNotBlank())
            for (notice in OpenNotice.entries) assertTrue(notice.text.isNotBlank())
            assertTrue(readingText(1, 10, false).isNotBlank())
            assertTrue(readingText(1, 10, true).isNotBlank())
            assertTrue(assignedText("Сад", bare = true).isNotBlank())
            assertTrue(filedText(true, "Сад", bare = true).isNotBlank())
            assertTrue(AxonoryTexts.current.assignHint(true).isNotBlank())
            assertTrue(Backlog(knowledgeIndex(emptyList()), null, emptyList()).summary.isNotBlank())
            assertEquals("Текст заметок индексируется в фоне (3 из 10). Названия и свойства уже доступны.", searchPartialHint(3, 10))
            assertEquals("«a.md» перемещён или удалён. Результаты обновлены.", searchStale("a.md"))
            assertEquals("5 результатов", searchResultCount(5, 5))
            assertEquals("Показано 100 из 250", searchResultCount(100, 250))
            assertEquals(
                listOf("Проект", "Задача", "Заметка", "Inbox"),
                com.ifyou.axonory.search.SearchKind.entries.map { it.label },
            )
        } finally {
            AxonoryTexts.useLanguage("en")
        }
        assertEquals("Untitled", UNTITLED)
        assertEquals("Root", folderTitle(""))
        for (flaw in com.ifyou.axonory.knowledge.TitleFlaw.entries) assertTrue(flaw.text.isNotBlank())
        for (flaw in com.ifyou.axonory.forms.PathFlaw.entries) assertTrue(flaw.text.isNotBlank())
        for (flaw in com.ifyou.axonory.forms.FolderFlaw.entries) assertTrue(flaw.text.isNotBlank())
        assertTrue(readingText(1, 10, false).isNotBlank())
        assertTrue(readingText(1, 10, true).isNotBlank())
        assertTrue(assignedText("Garden", bare = true).isNotBlank())
        assertTrue(filedText(true, "Garden", bare = true).isNotBlank())
        assertTrue(AxonoryTexts.current.assignHint(true).isNotBlank())
        assertTrue(Backlog(knowledgeIndex(emptyList()), null, emptyList()).summary.isNotBlank())
        assertEquals("Indexing note text in background (3 of 10). Titles and properties are ready.", searchPartialHint(3, 10))
        assertEquals("“a.md” was moved or deleted. Results refreshed.", searchStale("a.md"))
        assertEquals("1 result", searchResultCount(1, 1))
        assertEquals("Showing 100 of 250", searchResultCount(100, 250))
        assertEquals(
            listOf("Project", "Task", "Note", "Inbox"),
            com.ifyou.axonory.search.SearchKind.entries.map { it.label },
        )
    }
}
