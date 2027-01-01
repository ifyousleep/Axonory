package com.ifyou.axonory.window

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaceTest {
    private fun way(place: Place, working: Boolean = true) = generateSequence(place) { it.back(working) }.drop(1).toList()
    private val inbox = Place(Route.Inbox)
    private val projects = Place(Route.Projects)

    @Test fun everyWayBackEndsInTheInbox() {
        val garden = Place(Route.Project("Сад"))
        assertEquals(
            listOf(garden.copy(pick = Pick.Card("a")), garden, projects, inbox),
            way(garden.copy(pick = Pick.Card("a"), source = true)),
        )
        val notes = Place(Route.Notes("Сад"), Pick.Card("a"), source = true)
        assertEquals(listOf(Place(Route.Notes("Сад")), projects, inbox), way(notes))
        assertEquals(listOf(Place(Route.Loose), projects, inbox), way(Place(Route.Loose, Pick.Card("a"), source = true)))
        val forest = Place(Route.Folder("Лес/Кедр"))
        assertEquals(
            listOf(forest, Place(Route.Folder("Лес")), Place(Route.Folder("")), inbox),
            way(forest.copy(pick = Pick.Note("Лес/Кедр/а.md"))),
        )
        assertEquals(emptyList(), way(inbox))
    }

    @Test fun projectFoldersReturnToTheRowThatHasOpenedThem() {
        fun at(path: String?, top: String = "Лес/План") = Place(Route.Notes("Сад", path?.let { ProjectFolder(it, top) }), from = inbox)
        val deep = at("Лес/План/Звук/Птицы")
        assertEquals(
            listOf(deep, at("Лес/План/Звук"), at("Лес/План"), at(null), inbox),
            way(deep.copy(pick = Pick.Card("a"), source = true, from = deep)),
        )
        assertEquals(at(null), at("Лес/Планы").back(true))
        assertEquals("Лес/План", at("Лес/План").inside)
        assertEquals(listOf("Лес/План", "Лес/План/Звук"), at("Лес/План/Звук").projectFolders)
        assertEquals(emptyList(), at(null).projectFolders)
        assertEquals(at("Лес/План/Звук").copy(from = null), at("Лес/План").entering("Сад", "Лес/План/Звук"))
        // Neither another row of the project nor another project goes on from the open folder.
        assertEquals(at("Лес/Планы", "Лес/Планы").copy(from = null), at("Лес/План").entering("Сад", "Лес/Планы"))
        assertEquals(ProjectFolder("Лес/План/Звук"), (at("Лес/План").entering("Дом", "Лес/План/Звук").route as Route.Notes).folder)
    }

    @Test fun filesReturnToProjectsOnlyAfterTheEditorAndAllFolders() {
        val folder = Place(Route.Folder("Лес/Кедр"), from = projects)
        val file = folder.copy(pick = Pick.Note("Лес/Кедр/а.md"))
        assertEquals(
            listOf(file, folder, Place(Route.Folder("Лес"), from = projects), Place(Route.Folder(""), from = projects), projects, inbox),
            way(Place(Route.Project("Лес"), Pick.Card("a"), from = file)),
        )
    }

    @Test fun theFoldersBelowAreThoseOfTheWayBack() {
        val folder = Place(Route.Folder("Лес/Ручей"), from = projects)
        val all = listOf("", "Лес", "Лес/Ручей")
        assertEquals(all, folder.folders)
        assertEquals(all, Place(Route.Trash, from = folder).folders)
        // A link leads away from the folder, and the way back ends in it.
        val note = folder.copy(pick = Pick.Note("Лес/Ручей/Тропа.md"), page = true)
        assertEquals(all, Place(Route.Folder("Сад"), Pick.Note("Сад/Дом.md"), from = note).folders)
        assertEquals(listOf(""), Place(Route.Folder("")).folders)
        assertEquals(emptyList(), projects.folders)
    }

    @Test fun demoHasNoInboxToReturnTo() =
        assertEquals(listOf(Place(Route.Folder(""))), way(Place(Route.Folder(""), Pick.Note("а.md")), working = false))

    @Test fun cardAndTrashReturnToWhatTheyCover() {
        val file = Place(Route.Folder("Лес"), Pick.Note("Лес/План.md"))
        assertEquals(file, Place(Route.Project("Лес"), Pick.Card("a"), from = file).back(true))
        assertEquals(file, Place(Route.Trash, from = file).back(true))
        assertEquals(file, Place(Route.Trash, Pick.Card("a"), from = file).list.back(true))
    }
}
