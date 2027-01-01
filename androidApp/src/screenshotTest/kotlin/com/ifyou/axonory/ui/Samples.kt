package com.ifyou.axonory.ui

import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.forms.Filling
import com.ifyou.axonory.forms.Form
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.notes.textLinks
import com.ifyou.axonory.ui.forms.FormState
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.LinkWays
import com.ifyou.axonory.window.WindowState

/** A small vault for the pictures. Nothing here depends on the clock, the disk or the language of the machine. */
internal object Samples {
    val plan = note(
        "Forest/Plan.md",
        "type" to "task",
        "title" to "Plant cedar",
        "project" to "Forest",
        "status" to "open",
        "priority" to "P1",
    )
    private val notes = listOf(
        note("Forest/Forest.md", "type" to "project", "title" to "Forest", "project" to "Forest"),
        note("Garden/Garden.md", "type" to "project", "title" to "Garden", "project" to "Garden"),
        plan,
        note(
            "Forest/Map.md",
            "type" to "task",
            "title" to "Draw a map of the paths",
            "project" to "Forest",
            "status" to "in-progress",
            "priority" to "P2",
        ),
        note(
            "Forest/Tools.md",
            "type" to "task",
            "title" to "Borrow tools from the neighbors before the ground freezes",
            "project" to "Forest",
            "status" to "blocked",
        ),
        note("Forest/Permit.md", "type" to "task", "title" to "Ask for a permit", "project" to "Forest", "status" to "done"),
        note("Forest/Notes/Soil.md", "title" to "Soil samples", "project" to "Forest"),
        note("Forest/Notes/Birds.md", "title" to "Birds seen in April", "project" to "Forest"),
        note("Reading.md", "title" to "Books to read"),
        note("Ideas/Bench.md", "title" to "A bench by the pond"),
        note("Broken.md", "type" to "task", "title" to "Water the ferns", "status" to "open"),
        note("Inbox/1.md", "type" to "note").copy(inboxPreview = "Call the nursery\nThey close at six on Fridays"),
        note("Inbox/2.md", "type" to "note").copy(inboxPreview = "Compare the prices of saplings"),
    )
    val projects = listOf("Forest", "Garden")
    private val folders = listOf("Forest", "Forest/Design", "Forest/Notes", "Forest/Notes/Maps", "Garden", "Ideas", "Inbox")
    val forest = Backlog(knowledgeIndex(notes), "Forest", folders = folders)
    val loose = Backlog(knowledgeIndex(notes), null)
    val empty = Backlog(knowledgeIndex(emptyList()), null)
    val text = """
        # Plant cedar

        Ask the neighbors about **saplings** and read [[Soil samples]].

        - [x] Choose a sunny place
        - [ ] Dig before the ground freezes

        > Cedar grows slowly, so leave it room.
    """.trimIndent()

    val links = """
        ## Before planting

        Read [[Soil samples]] first, then **[[Birds|the birds]]**.

        - [ ] Ask about the [[Fence]], it is not written down
        - [ ] Choose between two files named [[Reading]]
        - [x] Look at ![[map.png]] and at [the shop](https://example.invalid)
    """.trimIndent()

    /** The ways in [text]. */
    val ways = LinkWays(textLinks(text).mapNotNull { it.link }.associateWith { LinkWay(LinkState.NOTE) })

    fun way(target: String) = when (target) {
        "Fence" -> LinkWay(LinkState.MISSING)
        "Reading" -> LinkWay(LinkState.AMBIGUOUS)
        "map.png" -> LinkWay(LinkState.ATTACHMENT)
        "https" -> LinkWay(LinkState.EXTERNAL)
        else -> LinkWay(LinkState.NOTE)
    }

    fun note(path: String, vararg fields: Pair<String, String>) = KnowledgeNote(
        Version(address(path), path, "1"),
        fields.associate { (key, value) -> key to Property.Scalar(value) },
        invalidHeader = false,
        links = emptyList(),
    )

    fun form(kind: FormKind, title: String, project: String? = null): FormState {
        val form = Form(kind, "preview", id = "new", title = title, project = project, priority = Priority.MEDIUM)
        return FormState(form, TextFieldValue(form.name), Filling(WindowState(board = forest), form), refused = null)
    }

    fun folderForm(title: String, folder: String): FormState {
        val form = Form(FormKind.Folder, "preview", id = "new", title = title, project = "Forest", folder = folder)
        return FormState(form, TextFieldValue(), Filling(WindowState(board = forest), form), refused = null, listOf("") + folders)
    }

    private fun address(path: String) = requireNotNull(Paths.document("preview", path))
}

/** A saved note. The pictures never write. */
internal class SampleDocument(private val note: KnowledgeNote, override val body: String) : Document {
    override val id = note.version.address
    override val version = note.version
    override val source = false
    override val initial = body
    override val notice = null
    override val conflict = false
    override val missing = false
    override val hasDraft = false
    override fun describe() = note
    override fun checkpoint(value: String) = true
    override fun save(value: String): Outcome = error("A picture is not saved")
    override fun discard(): Outcome = error("A picture is not saved")
    override fun acceptDisk(): Outcome = error("A picture is not saved")
    override fun saveCopy(value: String): Outcome = error("A picture is not saved")
}
