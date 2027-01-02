package com.ifyou.axonory.contract

import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.Note
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Arrival
import com.ifyou.axonory.window.Browser
import com.ifyou.axonory.window.Door
import com.ifyou.axonory.window.Found
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent

private const val NOTE = "a.md"

private object Notes : ImportSource {
    private val texts = mapOf(NOTE to "альфа")
    override fun childrenAt(folder: String) = texts.keys.map { Item(it, false) }
    override fun load(path: String, binary: Boolean) = texts.getValue(path)
}

internal class ContractFiles(
    override val identity: String,
    override val visible: Boolean,
    val names: MutableMap<String, String> = mutableMapOf(),
) : WorkingFiles {
    var refuses: (String) -> Boolean = { false }
    override fun mkdir(path: String) = Status.OK
    override fun digest(text: String) = text.hashCode().toString()
    override fun fetch(name: String) = FileValue(names[name])
    override fun put(name: String, expected: String?, value: String?): Status {
        if (refuses(name)) return Status.ACCESS
        if (names[name] != expected) return Status.CONFLICT
        if (value == null) names.remove(name) else names[name] = value
        return Status.OK
    }

    fun copy() = WorkingVault(ContractFiles(identity, visible, names.toMutableMap()))
}

private class ContractShelf(files: ContractFiles) : Browser {
    val vault = WorkingVault(files)
    override val key = files.identity
    override val label = "drive-contract"
    override val notes = vault
    override val portable = true
}

/** One window with an open vault of its own, for the contracts of Drive operations. */
internal class ContractRun(val bench: Stage1OwnerBench, val openBench: () -> Stage1OwnerBench, val name: String) {
    val window = bench.window
    val desk = bench.desk
    val files = ContractFiles("00000000-0000-4000-8000-00000000000c", visible = true)

    init {
        val shelf = ContractShelf(files)
        same(Status.OK, shelf.vault.initialize(Notes).status, "new vault")
        window.accept(
            WindowIntent.Enter(
                object : Door {
                    override fun open() = Found(
                        Arrival(
                            shelf,
                            shelf.vault.store,
                            Place(Route.Folder("")),
                            emptyList(),
                            emptySet(),
                            whole = false,
                            greeting = null,
                        ),
                    )

                    override fun leaving() = Unit
                    override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                    override fun failed() = error("$name: vault failed to open")
                },
            ),
        )
        settle()
        window.accept(WindowIntent.Go(Place(Route.Folder(""), Pick.Note(NOTE)), null))
        settle()
        same("альфа", desk.text(), "initial note text")
    }

    fun check(right: Boolean, message: () -> String) {
        if (!right) error("$name: ${message()}")
    }

    fun same(expected: Any?, found: Any?, what: String) = check(expected == found) { "$what: expected $expected, found $found" }

    fun settle() = repeat(12) {
        bench.work()
        bench.show()
        bench.network()
        bench.work()
        bench.show()
    }

    fun file() = files.names["/$NOTE"]?.let { Note(it).body }
    fun draft() = checkNotNull(files.copy().read(NOTE).document).takeIf { it.hasDraft }?.initial
}
