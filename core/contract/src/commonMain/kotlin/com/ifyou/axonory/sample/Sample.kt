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
