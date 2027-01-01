package com.ifyou.axonory.views

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectFoldersTest {
    private fun note(path: String, project: String?, type: String = "note") = KnowledgeNote(
        Version(requireNotNull(Paths.document("test", path)), path, "1"),
        listOfNotNull("type" to type, project?.let { "project" to it }).associate { it.first to Property.Scalar(it.second) },
        invalidHeader = false,
        links = emptyList(),
    )
    private fun about(path: String, project: String) = note(path, project, "project")
    private fun board(project: String, folders: List<String>, vararg notes: KnowledgeNote) =
        Backlog(knowledgeIndex(notes.toList()), project, folders = folders)
    private fun Backlog.rows(folder: String? = null) = folderRows(folder).map { it.title to it.notes }

    @Test fun foldersLieNextToTheDescription() {
        val board = board(
            "Лес",
            listOf("П", "П/Лес", "П/Лес/Дизайн", "П/Лес/архив", "П/Лес/Дизайн/Знаки", "П/Сад", "П/Сад/Пусто"),
            about("П/Лес/spec.md", "Лес"),
            note("П/Лес/а.md", "Лес"),
            note("П/Лес/Дизайн/Знаки/б.md", "Лес"),
            note("П/Лес/архив/в.md", "Сад"),
        )
        assertEquals("П/Лес", board.folderRoot)
        assertEquals(listOf("архив" to 0, "Дизайн" to 1), board.rows())
        assertEquals(listOf("Знаки" to 1), board.rows("П/Лес/Дизайн"))
        assertEquals(listOf("П/Лес/Дизайн/Знаки/б.md"), board.filedIn("П/Лес/Дизайн/Знаки").map { it.path })
        assertTrue(board.filedIn("П/Лес/архив").isEmpty())
        assertEquals(2, board.filed(null).size)
        assertTrue(board.hasFolder("П/Лес/архив") && board.reaches("П/Лес/Новая"))
        assertFalse(board.hasFolder("П/Сад/Пусто") || board.reaches("П/Сад/Новая") || board.reaches("П/Лес"))
    }

    @Test fun projectsThatShareAFolderGetTheirOwn() {
        val notes = arrayOf(about("П/лес.md", "Лес: план"), about("П/сад.md", "Сад"))
        assertEquals("П/Лес- план", board("Лес: план", listOf("П"), *notes).folderRoot)
        // A folder that is there keeps its spelling.
        val board = board("Сад", listOf("П", "П/сад", "П/сад/Дизайн", "П/Лес- план", "П/Лес- план/Звук"), *notes)
        assertEquals("П/сад", board.folderRoot)
        assertEquals(listOf("Дизайн" to 0), board.rows())
        assertEquals("Лес", board("Лес", emptyList(), about("Лес.md", "Лес")).folderRoot)
    }

    @Test fun projectsNeverShareAPlace() {
        // The portable names are the same. The file with this name decides, not the order.
        val notes = arrayOf(about("A-B 2.md", "A*B"), about("A-B.md", "A:B"), about("z.md", "A?B"))
        val folders = listOf("A-B", "A-B/Пусто", "a-b 2", "a-b 2/Дизайн")
        val boards = listOf("A:B", "A*B", "A?B").map { board(it, folders, *notes) }
        assertEquals(listOf<String?>("A-B", "a-b 2", "A-B 3"), boards.map { it.folderRoot })
        assertEquals(listOf(listOf("Пусто" to 0), listOf("Дизайн" to 0), emptyList()), boards.map { it.rows() })
        assertEquals(listOf(true, false, false), boards.map { it.reaches("A-B/Новая") })
        assertEquals(
            listOf<String?>("A-B", "a-b 2", "A-B 3"),
            listOf("A:B", "A*B", "A?B").map {
                board(it, folders, *notes.reversedArray()).folderRoot
            },
        )
    }

    @Test fun aFolderThatIsAProjectIsNotOfferedToAnother() {
        val notes = arrayOf(about("Сад.md", "Сад"), about("Сад/о.md", "Дом"))
        val folders = listOf("Сад", "Сад/Пусто")
        assertEquals("Сад" to listOf("Пусто" to 0), board("Дом", folders, *notes).let { it.folderRoot to it.rows() })
        assertEquals("Сад 2" to emptyList(), board("Сад", folders, *notes).let { it.folderRoot to it.rows() })
    }

    @Test fun aProjectInsideAnotherOneKeepsItsFolders() {
        val notes = arrayOf(about("Лес/о.md", "Лес"), about("Лес/Сад/о.md", "Сад"), note("Лес/Сад/Общее/а.md", "Лес"))
        val folders = listOf("Лес", "Лес/Сад", "Лес/Сад/Общее", "Лес/Сад/Пусто", "Лес/Дизайн")
        val forest = board("Лес", folders, *notes)
        assertEquals(listOf("Дизайн" to 0, "Сад" to 1), forest.rows())
        assertEquals(listOf("Общее" to 1), forest.rows("Лес/Сад"))
        assertFalse(forest.reaches("Лес/Сад/Новая"))
        assertEquals(listOf("Общее" to 0, "Пусто" to 0), board("Сад", folders, *notes).rows())
    }

    @Test fun notesThatLieApartBringTheirFolder() {
        val folders = listOf("Лес", "Лес/Дизайн", "Архив", "Архив/Лес", "Архив/Лес/Старое", "Архив/Пусто")
        val notes = arrayOf(note("Архив/Лес/а.md", "Лес"), note("Архив/Лес/Старое/б.md", "Лес"), note("в.md", "Лес"))
        val board = board("Лес", folders, about("Лес.md", "Лес"), *notes)
        assertEquals(listOf("Дизайн" to 0, "Архив/Лес" to 2), board.rows())
        assertEquals(listOf("Старое" to 1), board.rows("Архив/Лес"))
        // Without a description nothing is proposed, and the folders with notes stay.
        val lost = board("Лес", folders, *notes)
        assertNull(lost.folderRoot)
        assertEquals(listOf("Архив/Лес" to 2), lost.rows())
        assertFalse(lost.reaches("Лес/Новая"))
    }
}
