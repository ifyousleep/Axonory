package com.ifyou.axonory.sample

import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths

/** A fresh managed import for exercising the same workflow in both shells. */
object Sample : ImportSource {
    private fun card(project: String, title: String, priority: String, status: String): String {
        val header = """
            ---
            type: task
            title: "$title"
            project: $project
            status: '$status'  # keep
            priority: $priority
            tags: [сад, task]
            custom:
              status: open
              label: 🌱
            ---
        """.trimIndent().replace("\n", "\r\n")
        val body = "# $title\n[[Лес/План|Ссылка]] и [[План]]  "
        val crlf = "\r\n"
        return "\uFEFF$header$crlf$body$crlf"
    }

    private val data = mapOf(
        "Лес/План.md" to card("Лес", "Посадить кедр", "high", "open"),
        "Лес/Полив.md" to card("Лес", "Полить клён", "low", "in-progress"),
        "Лес/Семена.md" to card("Лес", "Купить семена", "medium", "done"),
        "Сад/План.md" to card("Сад", "Собрать яблоки", "medium", "open"),
    )
    override fun legacy(path: String) = FileValue(null)
    override fun childrenAt(folder: String) = if (folder.isEmpty()) {
        listOf(Item("Лес", true), Item("Сад", true))
    } else {
        data.keys.filter { Paths.parent(it) == folder }.map { Item(it.substringAfterLast('/'), false) }
    }
    override fun load(path: String, binary: Boolean) = data.getValue(path)
}

/** The sample as the apps offer it: English-first, with valid project descriptions and an Inbox entry to triage. */
object Example : ImportSource {
    private fun card(project: String, title: String, priority: String, status: String): String {
        val header = """
            ---
            type: task
            title: "$title"
            project: $project
            status: '$status'  # keep
            priority: $priority
            tags: [garden, task]
            custom:
              status: open
              label: 🌱
            ---
        """.trimIndent().replace("\n", "\r\n")
        val body = "# $title\n[[Forest/Plan|Link]] and [[Plan]]  "
        val crlf = "\r\n"
        return "\uFEFF$header$crlf$body$crlf"
    }

    private val data = mapOf(
        "Forest/Plan.md" to card("Forest", "Plant cedar", "high", "open"),
        "Forest/Watering.md" to card("Forest", "Water maple", "low", "in-progress"),
        "Forest/Seeds.md" to card("Forest", "Buy seeds", "medium", "done"),
        "Garden/Plan.md" to card("Garden", "Harvest apples", "medium", "open"),
        "Forest.md" to """
            ---
            type: project
            project: Forest
            ---
            # Forest
            What to plant and water this spring.
        """.trimIndent() + "\n",
        "Garden.md" to """
            ---
            type: project
            project: Garden
            ---
            # Garden
            Harvest and preserves.
        """.trimIndent() + "\n",
        "Inbox-7b1f4c52-3f0e-4d8a-9a57-2c6d1e90b3a4.md" to """
            ---
            type: note
            status: inbox
            ---
            Ask neighbors about saplings
            They promised to share cherry cuttings.
        """.trimIndent(),
    )

    override fun legacy(path: String) = FileValue(null)
    override fun childrenAt(folder: String) = when (folder) {
        "" -> listOf(Item("Forest", true), Item("Garden", true)) +
            data.keys.filter { '/' !in it }.map { Item(it, false) }

        else -> data.keys.filter { Paths.parent(it) == folder }.map { Item(it.substringAfterLast('/'), false) }
    }
    override fun load(path: String, binary: Boolean) = data.getValue(path)
}
