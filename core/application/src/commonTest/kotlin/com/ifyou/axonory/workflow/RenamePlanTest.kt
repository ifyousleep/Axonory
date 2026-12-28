package com.ifyou.axonory.workflow

import com.ifyou.axonory.contract.MemoryStore
import com.ifyou.axonory.knowledge.FileRef
import com.ifyou.axonory.knowledge.LinkForm
import com.ifyou.axonory.knowledge.NoteLink
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The plan of a rename on its own. The same commands on real files are tested together with the vault. */
class RenamePlanTest {
    private val store = MemoryStore().also { it.files += FileRef("рис", "Вложения/план.png") }
    private val ws = Workspace(store)

    /** The notes in memory have no text, so their links are put beside it. */
    private fun note(path: String, vararg links: NoteLink): Version {
        val id = path.substringBeforeLast('.')
        val made = store.create(id, path, NewNote.Project(id.replace('/', ' '))).note!!
        store.notes[id] = made.copy(links = links.toList(), properties = made.properties + ("моё" to Property.Scalar("да")))
        return made.version
    }
    private fun markdown(target: String) = NoteLink(target, "x", LinkForm.MARKDOWN)
    private fun targets(id: String) = store.notes.getValue(id).links.map { it.target }
    private fun state() = store.notes.values.associate { it.path to (it.links to it.properties) }

    private val home = note(
        "Лес/Полив.md",
        NoteLink("Полив", null),
        markdown("Сад.md"),
        markdown("../Вложения/план.png"),
        markdown("нет.png"),
    )
    private val garden = note("Лес/Сад.md", markdown("Полив.md"), NoteLink("Нет", null))
    private val journal = note("Журнал.md", NoteLink("Полив", "он"), NoteLink("Лес/Полив", null, embed = true), NoteLink("Сад", null))
    private val other = note("Другое.md", NoteLink("Сад", null))

    @Test fun linksGoWithTheNoteAndBack() {
        val before = state()
        val preview = ws.plan(home, "Вода.md")
        val plan = assertNotNull(preview.plan)
        assertEquals(listOf("нет.png"), preview.strays.map { it.target })
        assertEquals(setOf(home, garden, journal), plan.links.map { it.note }.toSet())
        assertEquals(before, state())

        val done = ws.execute(plan)
        assertEquals(Status.OK, done.status)
        assertEquals("Вода.md", done.saved?.address?.path)
        assertEquals(listOf("Вода", "/Лес/Сад.md", "/Вложения/план.png", "нет.png"), targets("Лес/Полив"))
        assertEquals(listOf("../Вода.md", "Нет"), targets("Лес/Сад"))
        assertEquals(listOf("Вода", "/Вода", "Сад"), targets("Журнал"))
        assertEquals(other, store.notes.getValue("Другое").version)
        assertEquals(Status.CONFLICT, ws.execute(plan).status)
        assertEquals(Status.OK, ws.execute(assertNotNull(done.undo)).status)
        assertEquals(before, state())
    }

    @Test fun aRefusalOnTheWayLeavesAWayBack() {
        val before = state()
        for (broken in listOf("Лес/Полив.md", "Вода.md")) {
            val plan = ws.plan(store.notes.getValue("Лес/Полив").version, "Вода.md").plan!!
            store.refuse = { path -> Status.ACCESS.takeIf { path == broken } }
            val stopped = ws.execute(plan)
            assertEquals(Status.ACCESS, stopped.status)
            assertNull(stopped.saved)
            store.refuse = { null }
            // The note is where it was, and the links that have been written wait for the rest.
            assertEquals("Лес/Полив.md", store.notes.getValue("Лес/Полив").path)
            assertEquals(Status.OK, ws.execute(assertNotNull(stopped.undo)).status)
            assertEquals(before, state())
        }
        // The whole vault goes away between two notes and comes back.
        var away = false
        store.refuse = { path ->
            if (path == "Лес/Полив.md") away = true
            Status.ACCESS.takeIf { away }
        }
        val plan = ws.plan(store.notes.getValue("Лес/Полив").version, "Вода.md").plan!!
        val stopped = ws.execute(plan)
        assertEquals(Status.ACCESS, stopped.status)
        store.refuse = { null }
        assertEquals(Status.OK, ws.execute(assertNotNull(stopped.undo)).status)
        assertEquals(before, state())
        store.refuse = { path -> Status.ACCESS.takeIf { path.isNotEmpty() } }
        assertNull(ws.execute(ws.plan(store.notes.getValue("Лес/Полив").version, "Вода.md").plan!!).undo)
        store.refuse = { Status.ACCESS }
        assertEquals(Status.ACCESS, ws.plan(home, "Вода.md").status)
        assertEquals(Status.ACCESS, ws.execute(RenamePlan(home, "Вода.md", emptyList())).status)
    }

    @Test fun onlyTheVaultOfThePlanIsWritten() {
        val before = state()
        assertEquals(Status.CONFLICT to Reason.PATH_TAKEN, ws.plan(home, "журнал.md").let { it.status to it.problem?.reason })
        assertEquals(Status.CONFLICT, ws.plan(home.copy(revision = "?"), "Вода.md").status)
        assertEquals(Status.FAILED, ws.plan(home, "Вода.txt").status)
        assertEquals(Status.FAILED to Reason.BAD_NAME, ws.plan(home, "C#.md").let { it.status to it.problem?.reason })

        val plan = ws.plan(home, "Вода.md").plan!!
        store.drafted += journal.noteId
        assertEquals(Status.CONFLICT to Reason.HAS_DRAFT, ws.execute(plan).let { it.status to it.problem?.reason })
        store.drafted.clear()
        // Without its links the plan would break them.
        assertEquals(Status.CONFLICT, ws.execute(plan.copy(links = emptyList())).status)
        assertEquals(Status.FAILED, ws.execute(plan.copy(path = "../Вода.md")).status)
        assertEquals(before, state())
        store.create("Вода", "Вода.md", NewNote.Project("Вода"))
        assertEquals(Status.CONFLICT to Reason.PATH_TAKEN, ws.execute(plan).let { it.status to it.problem?.reason })
        store.notes -= "Вода"
        store.move(journal, "Дневник.md")
        assertEquals(Status.CONFLICT, ws.execute(plan).status)
        assertEquals(checkNotNull(Paths.document(store.identity, "Лес/Полив.md")), store.notes.getValue("Лес/Полив").version.address)
    }
}
