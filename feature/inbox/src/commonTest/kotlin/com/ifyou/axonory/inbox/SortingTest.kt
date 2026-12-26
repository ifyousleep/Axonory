package com.ifyou.axonory.inbox

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.window.Opened
import com.ifyou.axonory.window.WindowState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SortingTest {
    private fun note(id: String, type: String) = KnowledgeNote(
        Version(requireNotNull(Paths.document("vault", "$id.md")), id, "1"),
        mapOf("type" to Property.Scalar(type), "project" to Property.Scalar(id)),
        false,
        emptyList(),
        inboxPreview = "thought".takeIf { type == "note" },
    )

    private val scope = "Forest"
    private val context = WindowState(
        vault = Opened("vault", "Vault", portable = true, working = true),
        scope = "Garden",
        recent = scope,
        board = Backlog(knowledgeIndex(listOf(note(scope, "project"), note("Garden", "project"), note("entry", "note"))), scope),
    )

    @Test fun rememberedReceiverMustStillExist() {
        fun suggested(last: String) = Sorting(context, InboxState(receiver = last)).review("entry").project
        assertEquals("Garden", suggested("Garden"))
        assertEquals("Forest", suggested("Gone"))
    }

    /** A choice of a project does not make the proposed title the user's own, so it follows the text. */
    @Test fun proposalFollowsTheTextUntilItIsReplaced() {
        fun context(title: String?, lead: String) = note("entry", "note").let {
            val properties = it.properties - "project" + listOfNotNull(title?.let { text -> "title" to Property.Scalar(text) })
            val entry = KnowledgeNote(it.version, properties, false, emptyList(), inboxPreview = lead, lead = lead)
            context.copy(board = Backlog(knowledgeIndex(listOf(note("Garden", "project"), entry)), "Garden"))
        }
        val chosen = Sorting(context(null, "Plant"), InboxState()).review("entry").copy(project = "Garden")
        fun later(review: Review) = Sorting(context(null, "Plant trees"), InboxState(reviews = mapOf("entry" to review)))
        assertEquals("Plant trees" to "Garden", later(chosen).review("entry").let { it.title to it.project })
        assertFalse(later(chosen).typed("entry"))
        assertEquals("Dig", later(chosen.copy(title = "Dig")).review("entry").title)
        assertEquals("", later(chosen.copy(title = "")).review("entry").title)
        // The title that the record already has is not shortened.
        val long = "word ".repeat(30).trim()
        assertEquals(long, Sorting(context(long, "Plant"), InboxState()).review("entry").title)
    }

    @Test fun removedSelectionNeverSilentlyRedirectsACommand() {
        fun sorting(project: String) = Sorting(context, InboxState(reviews = mapOf("entry" to Review(project = project, title = "Plant"))))
        assertNull(sorting("Gone").review("entry").project)
        assertNull(sorting("Gone").command("entry"))
        val command = requireNotNull(sorting("Garden").command("entry"))
        assertEquals("Garden", command.project.noteId)
        assertEquals("entry", command.expected.noteId)
    }
}
