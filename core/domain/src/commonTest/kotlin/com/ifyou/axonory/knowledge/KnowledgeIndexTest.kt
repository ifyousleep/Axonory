package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KnowledgeIndexTest {
    private fun note(
        id: String,
        path: String,
        props: Map<String, Property> = emptyMap(),
        invalidHeader: Boolean = false,
        links: List<NoteLink> = emptyList(),
        inboxPreview: String? = null,
        lead: String? = null,
    ) = KnowledgeNote(
        version = Version(requireNotNull(Paths.document("vault", path)), id, "rev-1"),
        properties = props,
        invalidHeader = invalidHeader,
        links = links,
        inboxPreview = inboxPreview,
        lead = lead,
    )

    @Test fun knowledgeNotePropertiesFlagsAndIssues() {
        val bare = note("1", "Notes/Bare.md")
        assertTrue(bare.bare)
        assertTrue(bare.plain)
        assertTrue(bare.assignable)
        assertFalse(bare.oddProject)
        assertEquals(emptyList(), bare.tags)
        assertEquals(Property.Missing, bare.property("missing"))
        assertNull(bare.issue)

        val broken = note("2", "Broken.md", props = mapOf("title" to Property.Scalar("X")), invalidHeader = true)
        assertEquals(Property.Invalid, broken.property("title"))
        assertFalse(broken.bare)
        assertFalse(broken.plain)
        assertTrue(broken.oddProject)
        assertFalse(broken.assignable)
        assertEquals(Issue.HEADER, broken.issue)

        val oddCase = note("3", "Odd.md", props = mapOf("Project" to Property.Scalar("Home")))
        assertTrue(oddCase.oddProject)
        assertFalse(oddCase.assignable)

        val nonScalarProject = note("4", "Seq.md", props = mapOf("project" to Property.Sequence(listOf("A"))))
        assertTrue(nonScalarProject.oddProject)
        assertFalse(nonScalarProject.assignable)

        val mapping = Property.Mapping(mapOf("k" to Property.Scalar("v")))
        val taggedScalar = note(
            "5",
            "Task.md",
            props = mapOf(
                "type" to Property.Scalar("task"),
                "priority" to Property.Scalar("high"),
                "tags" to Property.Scalar("solo"),
                "meta" to mapping,
            ),
        )
        assertEquals(listOf("solo"), taggedScalar.tags)
        assertEquals(Priority.HIGH, taggedScalar.priority)
        assertEquals(Issue.PROJECT, taggedScalar.issue)
        assertEquals(mapping, taggedScalar.property("meta"))

        // P0 has a sign only: the word was never a priority, so a file that says it is not rated by the app.
        fun rated(value: String) = note("7", "P.md", props = mapOf("type" to Property.Scalar("task"), "priority" to Property.Scalar(value)))
        assertEquals(Priority.URGENT, rated("P0").priority)
        assertEquals(Priority.URGENT, Priority.entries.first())
        assertEquals(listOf(Priority.HIGH, Priority.MEDIUM, Priority.LOW), listOf("high", "medium", "low").map { rated(it).priority })
        for (value in listOf("urgent", "p0", "P00", "HIGH")) assertNull(rated(value).priority, value)

        val taggedSeq = note(
            "6",
            "Project.md",
            props = mapOf(
                "type" to Property.Scalar("project"),
                "project" to Property.Scalar("Alpha"),
                "tags" to Property.Sequence(listOf("one", "two")),
            ),
        )
        assertEquals(NoteKind.PROJECT, taggedSeq.kind)
        assertEquals(listOf("one", "two"), taggedSeq.tags)
        assertNull(taggedSeq.issue)

        val inbox = note("7", "Inbox-note.md", inboxPreview = "preview text")
        assertFalse(inbox.plain)
        assertFalse(inbox.assignable)
    }

    @Test fun indexQueriesAndFilters() {
        val (p1, tLow, tHigh, tNone, dup1, dup2) = sampleNotes()
        val index = knowledgeIndex(listOf(tLow, tNone, p1, tHigh, dup1, dup2))
        assertEquals(tHigh, index.get("t2"))
        assertNull(index.get("missing"))

        assertEquals(listOf("t2", "t1", "d1", "d2", "p1", "t3"), index.query().map { it.version.noteId })
        assertEquals(
            listOf("t2"),
            index.query(NoteQuery(project = "Alpha", type = "task", status = TaskStatus.ACTIVE, priority = Priority.HIGH))
                .map { it.version.noteId },
        )
        assertEquals(listOf(p1), index.projects("alpha"))
        assertEquals(listOf(tHigh, tLow), index.cards("Alpha"))
        assertEquals(listOf(tHigh, tLow), index.cards("alpha"))
    }

    @Test fun indexResolvesLinksComparesAndUpdates() {
        val (p1, tLow, tHigh, tNone, dup1, dup2) = sampleNotes()
        val index = knowledgeIndex(listOf(tLow, tNone, p1, tHigh, dup1, dup2))

        val links = LinkIndex(index, emptyList())
        fun ids(link: NoteLink) = links.resolve(link, "").candidates.map { it.id }

        assertEquals(listOf("t2"), ids(NoteLink("/Tasks/A.MD", "alias")))
        assertEquals(listOf("p1"), ids(NoteLink("Alpha", null)))
        assertEquals(Resolution.MISSING, links.resolve(NoteLink("NoSuchNote", null), "").resolution)
        val twin = NoteLink("Caf\u00e9", null)
        assertEquals(Resolution.AMBIGUOUS, links.resolve(twin, "").resolution)
        assertEquals(listOf("d1", "d2"), ids(twin))

        assertSame(index, index.updated(emptyList(), emptySet()))
        val copy = knowledgeIndex(listOf(tLow, tNone, p1, tHigh, dup1, dup2))
        assertTrue(index.same(copy))

        val trimmed = index.updated(emptyList(), setOf("d2"))
        assertFalse(index.same(trimmed))
        assertEquals(Resolution.FOUND, LinkIndex(trimmed, emptyList()).resolve(twin, "").resolution)
    }

    private data class SampleNotes(
        val p1: KnowledgeNote,
        val tLow: KnowledgeNote,
        val tHigh: KnowledgeNote,
        val tNone: KnowledgeNote,
        val dup1: KnowledgeNote,
        val dup2: KnowledgeNote,
    )

    private fun sampleNotes(): SampleNotes {
        val p1 = note(
            "p1",
            "Projects/Alpha.md",
            props = mapOf("type" to Property.Scalar("project"), "project" to Property.Scalar("Alpha")),
        )
        val tLow = note(
            "t1",
            "Tasks/Z.md",
            props = mapOf(
                "type" to Property.Scalar("task"),
                "project" to Property.Scalar("Alpha"),
                "status" to Property.Scalar("open"),
                "priority" to Property.Scalar("P3"),
            ),
        )
        val tHigh = note(
            "t2",
            "Tasks/A.md",
            props = mapOf(
                "type" to Property.Scalar("task"),
                "project" to Property.Scalar("Alpha"),
                "status" to Property.Scalar("in-progress"),
                "priority" to Property.Scalar("P1"),
            ),
        )
        val tNone = note(
            "t3",
            "Tasks/B.md",
            props = mapOf(
                "type" to Property.Scalar("task"),
                "project" to Property.Scalar("Beta"),
                "status" to Property.Scalar("done"),
            ),
        )
        val dup1 = note("d1", "Dir1/Cafe\u0301.md")
        val dup2 = note("d2", "Dir2/Cafe\u0301.md")
        return SampleNotes(p1, tLow, tHigh, tNone, dup1, dup2)
    }

    @Test fun cardsMatchesNfdAndCaseVariants() {
        val task = note(
            "t1",
            "Tasks/Cafe.md",
            props = mapOf(
                "type" to Property.Scalar("task"),
                "project" to Property.Scalar("Cafe\u0301"),
                "status" to Property.Scalar("open"),
            ),
        )
        val index = knowledgeIndex(listOf(task))
        assertEquals(listOf(task), index.cards("Caf\u00e9"))
        assertEquals(task.taskSnapshot, task.taskSnapshot)
        assertEquals(task.taskSnapshot.hashCode(), task.taskSnapshot.hashCode())
        assertEquals(task.projectTask, task.projectTask)
        assertEquals(task.projectTask.hashCode(), task.projectTask.hashCode())
    }

    @Test fun labelFlawCoversAllValidationBranches() {
        assertNull(labelFlaw("Valid Title"))
        assertEquals(TitleFlaw.BLANK, labelFlaw("   "))
        assertEquals(TitleFlaw.LONG, labelFlaw("a".repeat(1025)))
        assertEquals(TitleFlaw.SEVERAL_LINES, labelFlaw("line1\nline2"))
        assertEquals(TitleFlaw.SEVERAL_LINES, labelFlaw("line1\u2028line2"))
        assertEquals(TitleFlaw.BAD_SYMBOL, labelFlaw("tab\there"))
        assertEquals(TitleFlaw.BAD_SYMBOL, labelFlaw("\uFEFFbad"))
        assertEquals(TitleFlaw.BAD_SYMBOL, labelFlaw("\uD83C"))
        assertEquals(TitleFlaw.SEPARATOR, labelFlaw("a/b", project = true))
        assertEquals(TitleFlaw.SEPARATOR, labelFlaw("a\\b", project = true))
        assertEquals(TitleFlaw.BAD_NAME, labelFlaw("..", project = true))
        assertNull(labelFlaw("Project Name", project = true))
    }

    @Test fun projectKeyEqualityAndFileNamesEdgeCases() {
        val k1 = projectKey("Cafe\u0301")
        val k2 = projectKey("caf\u00e9")
        assertEquals(k1, k2)
        assertEquals(k1.hashCode(), k2.hashCode())
        assertNotEquals<Any>(k1, "café")

        assertNull(FileNames.readable(".md"))
        assertNull(FileNames.readable("   .md"))
        assertEquals("Notes", FileNames.readable("Notes"))
        assertEquals("Notes", FileNames.readable("Notes.MD"))
    }
}
