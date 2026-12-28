package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeIndex
import com.ifyou.axonory.knowledge.LinkIndex
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.Resolution
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.RenamePlan
import com.ifyou.axonory.workflow.Workspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A rename that keeps the links, from the plan to the files and back, in a private vault and in a folder of the user. */
class RenameTest {
    private object Forest : ImportSource {
        val texts = mapOf(
            "Журнал.md" to "\uFEFF---\r\n# чужое\r\nпогода: {утро: [ясно, 5]} # как есть\r\nup: \"[[Полив]]\"\r\n---\r\n" +
                "[[Полив]] [[ полив.md |я]] [[Полив#Срок]] ![[Лес/Полив]]  \r\n[x](Лес/Полив.md#срок \"Имя\") `[[Полив]]`\r\n" +
                "| [[Полив\\|в таблице]] | [[Нет]] [[План]] [[Сад/План]] ![](Вложения/схема%20сада.png) |",
            "Лес/Полив.md" to "---\ntype: task\ntitle: Полив\nproject: Лес\nstatus: ждёт\nоценка: 3 # моя\n---\n" +
                "[[Полив]] [план](План.md) ![схема](<../Вложения/схема сада.png>) [себя](Полив.md) [[План]]\n",
            "Лес/План.md" to "[полив](./Полив.md) и [нет](Нет.md)",
            "Сад/План.md" to "---\nсломано\n---\n[полив](/Лес/Полив.md)",
            "Сад/Лук.md" to "Без ссылок",
            "Вложения/схема сада.png" to "AAAA",
        )
        override fun legacy(path: String) = FileValue(null)
        override fun childrenAt(folder: String): List<Item> {
            val inside = texts.keys.filter {
                folder.isEmpty() || it.startsWith("$folder/")
            }.map { it.removePrefix(folder).removePrefix("/") }
            return inside.map {
                it.substringBefore('/')
            }.distinct().map { Item(it, "$it/" in inside.joinToString("") { path -> "$path " }) }
        }
        override fun load(path: String, binary: Boolean) = texts.getValue(path)
    }

    private class Home(visible: Boolean) {
        val disk = WorkingTest.Disk(visible).also { assertEquals(Status.OK, WorkingVault(it).initialize(Forest).status) }
        val vault = WorkingVault(disk)
        val ws = Workspace(vault.store).also { assertEquals(Status.OK, it.rebuild()) }
        val index get() = ws.index!!
        fun version(path: String): Version = index.query().single { it.path == path }.version
        fun file(path: String) = if (disk.visible) "/$path" else version(path).noteId + ".md"
        fun text(path: String) = disk.files.getValue(file(path))

        /** The texts by their paths, as a new start finds them. */
        fun texts(): Map<String, String> {
            val fresh = Workspace(WorkingVault(disk).store).also { assertEquals(Status.OK, it.rebuild()) }
            return fresh.index!!.query().associate {
                it.path to
                    disk.files.getValue(if (disk.visible) "/${it.path}" else "${it.version.noteId}.md")
            }
        }
        fun plan(from: String, to: String): RenamePlan = ws.plan(version(from), to).let {
            assertEquals(Status.OK, it.status, "$from -> $to ${it.problem}")
            it.plan!!
        }

        /** Where every link of every note leads, by the ids of the files. */
        fun ways(index: KnowledgeIndex = this.index): Map<String, List<String?>> =
            LinkIndex(index, vault.store.attachments()!!).let { links ->
                index.query().associate { note -> note.version.noteId to note.links.map { links.resolve(it, note.path).found?.id } }
            }
    }

    private val notes = Forest.texts.filterKeys { it.endsWith(".md") }
    private fun each(action: Home.() -> Unit) = listOf(false, true).forEach { Home(it).action() }

    private val from = "Лес/Полив.md"
    private val to = "Сад/Вода и свет.md"
    private val expected = mapOf(
        "Журнал.md" to
            notes.getValue("Журнал.md").replace("\r\n[[Полив]]", "\r\n[[Вода и свет]]").replace("[[ полив.md ", "[[ Вода и свет.md ")
                .replace(
                    "[[Полив#",
                    "[[Вода и свет#",
                ).replace("![[Лес/Полив", "![[Сад/Вода и свет").replace("(Лес/Полив.md", "(Сад/Вода%20и%20свет.md")
                .replace("| [[Полив", "| [[Вода и свет"),
        to to notes.getValue(from).replace("\n[[Полив]]", "\n[[Вода и свет]]").replace("(План.md)", "(/Лес/План.md)")
            // The way to the attachment is right from the new folder, too.
            .replace("(Полив.md)", "(/Сад/Вода%20и%20свет.md)"),
        "Лес/План.md" to "[полив](../Сад/Вода%20и%20свет.md) и [нет](Нет.md)",
        "Сад/План.md" to "---\nсломано\n---\n[полив](/Сад/Вода%20и%20свет.md)",
        "Сад/Лук.md" to "Без ссылок",
    )

    @Test fun linksFollowANoteAndComeBack() = each {
        val ways = ways()
        val before = version(from)
        val untouched = version("Сад/Лук.md")
        val preview = plan(from, to)
        assertEquals(notes, texts())
        assertEquals(setOf("Журнал.md", from, "Лес/План.md", "Сад/План.md"), preview.links.map { it.note.address.path }.toSet())

        val done = ws.execute(preview)
        assertEquals(Status.OK, done.status)
        assertEquals(expected, texts())
        assertEquals(before.noteId to to, done.saved!!.let { it.noteId to it.address.path })
        assertEquals(done.saved, version(to))
        assertEquals(untouched, version("Сад/Лук.md"))
        assertEquals(ways, ways())
        // The index that followed the writes and the one from the files alone are the same.
        val reopened = Workspace(WorkingVault(disk).store).also { assertEquals(Status.OK, it.rebuild()) }.index!!
        assertTrue(reopened.same(index))
        assertEquals(ways, ways(reopened))
        assertEquals(Property.Scalar("3"), reopened.get(before.noteId)!!.property("оценка"))
        // The same plan is over, and its undo works once.
        assertEquals(Status.CONFLICT, ws.execute(preview).status)
        val undone = ws.execute(done.undo!!)
        assertEquals(Status.OK, undone.status)
        assertEquals(notes, texts())
        assertEquals(ways, ways())
        assertEquals(Status.CONFLICT, ws.execute(done.undo!!).status)
        // An undo is a change like any other.
        assertEquals(Status.OK, ws.execute(undone.undo!!).status)
        assertEquals(expected, texts())
    }

    @Test fun ownLinksAreRightAtAnotherDepth() = each {
        val ways = ways()
        val done = ws.execute(plan(from, "Полив.md"))
        assertEquals(Status.OK, done.status)
        assertEquals(
            notes.getValue(
                from,
            ).replace("(План.md)", "(/Лес/План.md)").replace("<../Вложения/схема сада.png>", "</Вложения/схема%20сада.png>"),
            text("Полив.md"),
        )
        assertEquals("[полив](../Полив.md) и [нет](Нет.md)", text("Лес/План.md"))
        assertTrue("![[/Полив]]" in text("Журнал.md"))
        assertEquals(ways, ways())
        assertEquals(Status.OK, ws.execute(done.undo!!).status)
        assertEquals(notes, texts())
    }

    @Test fun aNewTwinDoesNotTakeLinksOfOthers() = each {
        val ways = ways()
        // Two notes called Журнал: the links to the first one now need its whole path.
        vault.create("Ссылка.md", "[[Журнал]] [[журнал.md]] [[/Журнал]] [ж](Журнал.md)")
        ws.rebuild()
        val done = ws.execute(plan("Сад/Лук.md", "Сад/Журнал.md"))
        assertEquals(Status.OK, done.status)
        assertEquals("[[/Журнал]] [[/Журнал.md]] [[/Журнал]] [ж](Журнал.md)", texts()["Ссылка.md"])
        assertEquals(Status.OK, ws.execute(done.undo!!).status)
        assertEquals(notes + ("Ссылка.md" to "[[Журнал]] [[журнал.md]] [[/Журнал]] [ж](Журнал.md)"), texts())
        assertEquals(ways, ways() - version("Ссылка.md").noteId)
        // The other case of the same name is no other name for a link.
        assertEquals(emptyList(), plan("Сад/Лук.md", "Сад/ЛУК 2.md").links)
    }

    /** Whatever stops the work after any of its writes, every text is whole, and both ways out are open: go on or go back. */
    @Test fun stoppedAnywhereItCanGoOnOrBack() = each {
        val visible = disk.visible
        for (after in listOf(false, true)) {
            for (back in listOf(false, true)) {
                var stop = 0
                while (true) {
                    val vault = Home(visible)
                    val ways = vault.ways()
                    val plan = vault.plan(from, to)
                    var writes = 0
                    // Either the write is refused, or it is done and its answer is lost.
                    vault.disk.fail = { writes++ == stop && !after }
                    vault.disk.intrude = { _, _ -> if (after && writes == stop + 1) vault.disk.fail = { writes++ == stop + 1 } }
                    val result = vault.ws.execute(plan)
                    vault.disk.fail = { false }
                    vault.disk.intrude = { _, _ -> }
                    if (writes <= stop) break
                    val step = "write $stop, back $back, visible $visible"
                    assertEquals(Status.OK, vault.ws.rebuild(), step)
                    if (back) {
                        result.undo?.let { assertEquals(Status.OK, vault.ws.execute(it).status, step) }
                        assertEquals(notes, vault.texts(), step)
                    } else {
                        if (vault.index.query().any { it.path == from }) {
                            assertEquals(Status.OK, vault.ws.execute(vault.plan(from, to)).status, step)
                        }
                        assertEquals(expected, vault.texts(), step)
                    }
                    assertEquals(ways, vault.ways(), step)
                    stop++
                }
                assertTrue(stop > 10, "$stop")
            }
        }
    }

    @Test fun anotherVaultThanPlannedIsLeftAlone() = each {
        fun refused(plan: RenamePlan, status: Status = Status.CONFLICT, reason: Reason? = null, change: () -> Unit) {
            change()
            val before = disk.files.filterKeys { it.endsWith(".md") }
            val result = ws.execute(plan)
            assertEquals(status to reason, result.status to result.problem?.reason)
            assertNull(result.undo)
            assertEquals(before, disk.files.filterKeys { it.endsWith(".md") })
        }
        // A link that nobody has seen in the plan.
        refused(plan(from, to)) { assertEquals(Status.OK, vault.create("Новая.md", "[[Полив]]").status) }
        refused(plan(from, to)) { assertTrue(vault.read("Лес/План.md").document!!.let { it.save(it.body + "!") }.success) }
        refused(plan(from, to), reason = Reason.HAS_DRAFT) { assertTrue(vault.read("Журнал.md").document!!.checkpoint("черновик")) }
        assertTrue(vault.read("Журнал.md").document!!.discard().success)
        refused(plan(from, to), reason = Reason.PATH_TAKEN) { vault.create(to, "") }
        // A plan by somebody else must keep the links, too.
        val good = plan(from, "Лес/Вода.md")
        refused(good.copy(links = good.links.drop(1))) {}
        refused(good.copy(links = good.links.map { it.copy(targets = it.targets.mapValues { "Нет" }) })) {}
        refused(good.copy(path = "../x.md"), Status.FAILED) {}
        refused(good.copy(note = good.note.copy(noteId = "нет"))) {}
        assertEquals(Status.OK, ws.execute(good).status)
    }

    /** A new name may be the one that a broken link was waiting for, and one namesake less makes a link clear. */
    @Test fun linksThatWereOpenBeforeDoNotStopTheUndo() = each {
        for ((old, new) in listOf("Сад/Лук.md" to "Нет.md", "Сад/План.md" to "Сад/Посадки.md")) {
            val before = ways()
            val done = ws.execute(plan(old, new))
            assertNotEquals(before, ways())
            // Somebody has relied on the new name since, and taking it back would break the link.
            val later = vault.create("Позже.md", "[[${new.dropLast(3)}]]").document!!.version!!
            assertEquals(Status.CONFLICT, ws.execute(done.undo!!).status)
            vault.delete(later)
            val undone = ws.execute(done.undo!!)
            assertEquals(Status.OK, undone.status)
            assertEquals(notes, texts())
            assertEquals(before, ways())
            val again = ws.execute(undone.undo!!)
            assertEquals(Status.OK, again.status)
            assertEquals(Status.OK, ws.execute(again.undo!!).status)
            assertEquals(notes, texts())
        }
    }

    /** A file that was added past the app is not in the registry, and its link looks like any broken one. */
    @Test fun linksToUnknownFilesAreNamedAndStay() = each {
        val text = "![фото](фото.jpg) [нет](Нет.md) [[Нет]] [[./Нет]] [корень](/нет.png) [[Сад/Нет]] [вне](../../x) f[0](x)"
        vault.create("Лес/Дневник.md", text)
        ws.rebuild()
        fun strays(to: String) = ws.plan(version("Лес/Дневник.md"), to).strays.map { it.target }
        assertEquals(emptyList(), strays("Лес/Журнал.md"))
        assertEquals(listOf("фото.jpg", "Нет.md", "./Нет", "x"), strays("Сад/Дневник.md"))
        assertEquals(Status.OK, ws.execute(plan("Лес/Дневник.md", "Сад/Дневник.md")).status)
        assertEquals(text, text("Сад/Дневник.md"))
    }

    @Test fun impossibleNamesAreRefusedBeforeAnyWrite() = each {
        fun refusal(path: String) = ws.plan(version(from), path).let { it.status to it.problem?.reason }
        val before = disk.files.toMap()
        assertEquals(Status.CONFLICT to Reason.PATH_TAKEN, refusal("лес/план.md"))
        assertEquals(Status.CONFLICT to null, refusal(from))
        assertEquals(Status.FAILED to null, refusal("Лес/Полив.txt"))
        assertEquals(Status.FAILED to null, refusal("Лес/ .md"))
        // A wiki link cannot say this name.
        assertEquals(Status.FAILED to Reason.BAD_NAME, refusal("Лес/C#.md"))
        assertEquals(before, disk.files)
        assertEquals(Status.CONFLICT, ws.plan(version(from).copy(revision = "x"), to).status)
    }

    @Test fun filesThatAreGoneOrUnreadable() {
        val folder = Home(true)
        // A text that is gone has no links, and those to it stay as they are.
        folder.disk.files.remove("/Лес/План.md")
        val done = folder.ws.execute(folder.plan("Сад/План.md", "Сад/Посадки.md"))
        assertEquals(Status.OK, done.status)
        assertEquals(listOf("Лес/План.md"), folder.ws.skipped.map { it.path })
        assertTrue("[[Нет]] [[Посадки]] [[Сад/Посадки]] ![](Вложения/схема%20сада.png)" in folder.text("Журнал.md"))

        // An unreadable one may have links to anything.
        val torn = object : WorkingFiles by folder.disk {
            override fun fetch(name: String) = if (name == "/Сад/Лук.md") error("denied") else folder.disk.fetch(name)
        }
        val ws = Workspace(WorkingVault(torn).store).also { it.rebuild() }
        val note = ws.index!!.query().single { it.path == from }.version
        val refused = ws.plan(note, to)
        assertEquals(Status.FAILED to Reason.FILE_UNREADABLE, refused.status to refused.problem?.reason)
        val blind = ws.execute(RenamePlan(note, to, emptyList()))
        assertEquals(Status.FAILED to Reason.FILE_UNREADABLE, blind.status to blind.problem?.reason)
        folder.disk.files["log"] = "?"
        assertNull(folder.vault.store.attachments())
        assertNotEquals(Status.OK, folder.ws.plan(note, to).status)
        assertNotEquals(Status.OK, folder.ws.execute(RenamePlan(note, to, emptyList())).status)
    }

    /** Code, comments and escaped brackets say the old name on purpose. Between them stand links that have to follow. */
    @Test fun textThatOnlyLooksLikeALinkStays() = each {
        fun body(name: String, path: String) = "\uFEFF---\r\nзаметка: \"[[Полив]]\" # как есть\r\n---\r\n" +
            "\\[[Полив]] [\\[Полив]] \\[п](Полив.md) [[Полив]\\] [[$name]] \\![[$name]]\r\n\r\n" +
            "    [[Полив]] [п](Полив.md)\r\n\r\n\t![[Полив]]  \r\nабзац\r\n    [[$name|в абзаце]]\r\n\r\n" +
            "<!-- [[Полив]]\r\n\r\n[п](Полив.md) --> [[$name|за ним]] <!-- ![[Полив]] --> [п]($path)\r\n\r\n" +
            "- пункт\r\n    - [[$name|вложенный]]\r\n\r\n          [[Полив]]\r\n\r\n> [п]($path)\r\n>\r\n>     [[Полив]]\r\n\r\n" +
            "```\n<!-- [[Полив]]\n```\n[[$name|после кода]] `<!--` [[$name]]\r\n<!-- [[Полив]]\n\n[п](Полив.md) [[Полив]]"
        val body = body("Полив", "Полив.md")
        assertEquals(Status.OK, vault.create("Лес/Буквы.md", body).status)
        ws.rebuild()
        val ways = ways()
        val note = version("Лес/Буквы.md")
        val plan = plan(from, to)
        assertEquals(9, plan.links.single { it.note.noteId == note.noteId }.targets.size)
        val done = ws.execute(plan)
        assertEquals(Status.OK, done.status)
        assertEquals(expected + ("Лес/Буквы.md" to body("Вода и свет", "../Сад/Вода%20и%20свет.md")), texts())
        assertEquals(ways, ways())
        assertEquals(Status.OK, ws.execute(done.undo!!).status)
        // The same bytes, not only the same signs.
        assertEquals(body.encodeToByteArray().toList(), text("Лес/Буквы.md").encodeToByteArray().toList())
        assertEquals(notes + ("Лес/Буквы.md" to body), texts())
        assertEquals(ways, ways())
    }

    /** Tells whether a file is there and counts what is read of the attachments. */
    private class Listed(private val disk: WorkingTest.Disk) :
        WorkingFiles by disk,
        ListedFiles {
        val read = mutableListOf<String>()
        override fun fetch(name: String): FileValue {
            if (name.endsWith(".png") || name.endsWith(".bin")) read += name
            return disk.fetch(name)
        }
        override fun missing(names: List<String>) = names.filterTo(HashSet()) { it !in disk.files }
    }

    @Test fun anAttachmentThatIsGoneIsMissingUntilItIsBack() = each {
        val picture = "Вложения/схема сада.png"
        val name = if (disk.visible) "/$picture" else disk.files.keys.single { it.endsWith(".bin") }
        val data = disk.files.getValue(name)
        for (files in listOf(Listed(disk), disk, ScaleTest.Stamped(disk))) {
            val vault = WorkingVault(files)
            val ws = Workspace(vault.store)
            fun link() = ws.index!!.query().single { it.path == from }.let { note ->
                val links = LinkIndex(ws.index!!, vault.store.attachments()!!)
                links.resolve(note.links.single { it.embed }, note.path).resolution
            }
            for (there in listOf(true, false, true)) {
                if (there) disk.files[name] = data else disk.files.remove(name)
                assertEquals(Status.OK, ws.rebuild())
                assertEquals(if (there) Resolution.FOUND else Resolution.MISSING, link())
                // The row stays.
                assertEquals(1, vault.contents()!!.attachments)
            }
            disk.files.remove(name)
            // A link to nothing is named, stays as it is and does not stop the rename.
            val preview = ws.plan(ws.index!!.query().single { it.path == from }.version, "Полив.md")
            assertEquals(listOf("../Вложения/схема сада.png"), preview.strays.map { it.target })
            val done = ws.execute(preview.plan!!)
            assertEquals(Status.OK, done.status)
            disk.files[name] = data
            assertEquals(Status.OK, ws.execute(done.undo!!).status)
            assertEquals(notes, texts())
            assertEquals(Resolution.FOUND, link())
            if (files is Listed) assertEquals(emptyList(), files.read)
        }
    }

    @Test fun backlinksComeFromTheFilesAlone() {
        val disk = ScaleTest.Stamped(WorkingTest.Disk(visible = true).also { WorkingVault(it).initialize(Forest) })
        fun backlinks(ws: Workspace, store: WorkingVault): Map<String, List<String>> {
            assertEquals(Status.OK, ws.refresh())
            val links = LinkIndex(ws.index!!, store.store.attachments()!!)
            return (ws.index!!.query().map { it.version.noteId to it.path } + store.store.attachments()!!.map { it.id to it.path })
                .associate { (id, path) -> path to links.backlinks(id).map { it.path } }
        }
        fun restarted() = WorkingVault(disk).let { backlinks(Workspace(it.store).also { ws -> ws.rebuild() }, it) }
        val vault = WorkingVault(disk)
        val ws = Workspace(vault.store).also { it.rebuild() }
        val first = backlinks(ws, vault)
        assertEquals(listOf("Журнал.md", "Лес/План.md", "Сад/План.md"), first[from])
        assertEquals(listOf("Журнал.md", from), first["Вложения/схема сада.png"])
        assertEquals(first, restarted())
        // Changes by the app and by others reach the same answer with and without the memory of the app.
        val journal = assertNotNull(vault.read("Журнал.md").document)
        assertTrue(journal.save("[[Лук]]").success)
        assertEquals(listOf("Журнал.md"), backlinks(ws, vault)["Сад/Лук.md"])
        disk.edit("/Лес/План.md", "[лук](../Сад/Лук.md)")
        ws.rebuild()
        val now = backlinks(ws, vault)
        assertEquals(listOf("Журнал.md", "Лес/План.md"), now["Сад/Лук.md"])
        val copy = checkNotNull(disk.copy)
        for (kept in listOf(copy, null, "", copy.dropLast(3), copy.replaceFirst("SBK5", "SBK4"), copy.replaceFirst("Лук", "Нет"))) {
            disk.copy = kept
            assertEquals(now, restarted())
        }
    }
}
