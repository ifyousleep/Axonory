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
        scope = scope,
        board = Backlog(knowledgeIndex(listOf(note(scope, "project"), note("Garden", "project"), note("entry", "note"))), scope),
    )

    @Test fun rememberedReceiverMustStillExist() {
        fun suggested(last: String) = Sorting(context, InboxState(receiver = last)).review("entry").project
        assertEquals("Garden", suggested("Garden"))
        assertEquals("Forest", suggested("Gone"))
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
