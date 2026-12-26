package com.ifyou.axonory.vault

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PathsTest {
    @Test fun documentIdExposesFolderNameDirectoryKeyAndDraftName() {
        val nested = assertNotNull(Paths.document("v1", "Notes/Sub/Hello.md"))
        assertEquals("Notes/Sub", nested.folder)
        assertEquals("Hello.md", nested.name)
        assertEquals("2:v1Notes/Sub", nested.directoryKey)
        assertEquals("Hello.md".encodeToByteArray().toHexString() + ".draft", nested.draftName)

        val root = assertNotNull(Paths.document("vault", "Root.md"))
        assertEquals("", root.folder)
        assertEquals("Root.md", root.name)
        assertEquals("5:vault", root.directoryKey)
    }

    @Test fun problemFormatsPathAndReason() {
        val problem = Problem("Notes/a.md", Reason.FILE_MISSING, "target.md")
        assertEquals("Notes/a.md · FILE_MISSING", problem.toString())
        assertEquals("target.md", problem.target)
    }

    @Test fun itemHeadingRespectsDirectoriesNotesAndTechnicalNames() {
        assertNull(Item("Folder", directory = true).heading)
        assertEquals("Readable", Item("Readable.md", directory = false).heading)
        assertNull(Item("0f8fad5b-d9cb-469f-a165-70867728950e.md", directory = false).heading)

        val doc = assertNotNull(Paths.document("v", "0f8fad5b-d9cb-469f-a165-70867728950e.md"))
        val note = KnowledgeNote(
            version = Version(doc, "id-1", "r1"),
            properties = mapOf("title" to Property.Scalar("Titled Note")),
            invalidHeader = false,
            links = emptyList(),
        )
        val item = Item(doc.name, directory = false, hasDraft = true, unsupported = false, note = note)
        assertTrue(item.hasDraft)
        assertFalse(item.unsupported)
        assertEquals("Titled Note", item.heading)
    }

    @Test fun validNameAndValidFolderRejectUnsafeSegments() {
        assertTrue(Paths.validName("Note.md"))
        for (bad in listOf("", "  ", ".", "..", "a/b", "a\\b", "a\nb", "a\u0000b", "\uD83C")) {
            assertFalse(Paths.validName(bad), "expected invalid: $bad")
        }
        assertTrue(Paths.validFolder(""))
        assertTrue(Paths.validFolder("a/b/c"))
        assertFalse(Paths.validFolder("a/../b"))
        assertFalse(Paths.validFolder("a//b"))
    }

    @Test fun documentRejectsInvalidRootsExtensionsLengthsAndDepths() {
        assertNull(Paths.document("", "a.md"))
        assertNull(Paths.document(" ", "a.md"))
        assertNull(Paths.document("v", "a/../b.md"))
        assertNull(Paths.document("v", "notes.txt"))
        assertNotNull(Paths.document("v", "A.MD"))
        assertNotNull(Paths.document("v", "a".repeat(117) + ".md"))
        assertNull(Paths.document("v", "a".repeat(118) + ".md"))
        assertNotNull(Paths.document("v", "a/".repeat(63) + "b.md"))
        assertNull(Paths.document("v", "a/".repeat(64) + "b.md"))
    }

    @Test fun childAndParentNavigateFolders() {
        assertEquals("Note.md", Paths.child("", "Note.md"))
        assertEquals("Docs/Note.md", Paths.child("Docs", "Note.md"))
        assertEquals("", Paths.parent("Note.md"))
        assertEquals("Docs", Paths.parent("Docs/Note.md"))
        assertEquals("A/B", Paths.parent("A/B/Note.md"))
    }

    @Test fun fromDraftDecodesOnlyValidMarkdownDraftNames() {
        val encoded = "Привет.md".encodeToByteArray().toHexString() + ".draft"
        assertEquals("Привет.md", Paths.fromDraft(encoded))
        assertNull(Paths.fromDraft("not-a-draft.md"))
        assertNull(Paths.fromDraft("zzzz.draft"))
        assertNull(Paths.fromDraft("ff.draft"))
        assertNull(Paths.fromDraft("note.txt".encodeToByteArray().toHexString() + ".draft"))
        assertNull(Paths.fromDraft("a/b.md".encodeToByteArray().toHexString() + ".draft"))
    }

    @Test fun listingSortsFoldersFirstFiltersNoiseAndAttachesDrafts() {
        val entries = listOf(
            Item("z.md", directory = false),
            Item("b.txt", directory = false),
            Item("Docs", directory = true),
            Item("a.md", directory = false),
            Item("bad/name.md", directory = false),
        )
        val listed = assertNotNull(Paths.listing(entries, listOf("draft.md", "a.md")))
        assertEquals(listOf("Docs", "a.md", "draft.md", "z.md"), listed.map { it.name })
        assertTrue(listed[1].hasDraft)
        assertTrue(listed[2].hasDraft)

        assertNull(Paths.listing(listOf(Item("A.md", false), Item("a.md", false)), emptyList()))
        assertNull(Paths.listing(listOf(Item("Docs", true)), listOf("Docs")))
        assertNull(Paths.listing(emptyList(), listOf("bad/name.md")))
        assertNull(Paths.listing(emptyList(), listOf("note.txt")))
        assertNull(Paths.listing(listOf(Item("Note.md", false)), listOf("note.md")))
    }

    @Test fun folderNamesNormalizesPortableAndHiddenNames() {
        assertEquals("a-b-c.md", FolderNames.portable("a:b?c.md"))
        assertEquals("a-b", FolderNames.portable("a\tb"))
        assertEquals("name---", FolderNames.portable("name..."))
        assertEquals("-.md", FolderNames.portable(".md"))
        assertEquals("-hidden", FolderNames.portable(".hidden"))
        assertEquals("Clean.md", FolderNames.portable("Clean.md"))
        assertTrue(FolderNames.valid("Clean.md"))
        assertFalse(FolderNames.valid("a*b.md"))
        assertFalse(FolderNames.valid(".hidden"))
        assertFalse(FolderNames.valid(""))
    }
}
