package com.ifyou.axonory.sample

import com.ifyou.axonory.storage.*
import com.ifyou.axonory.vault.*

/** A fresh managed import for exercising the same workflow in both shells. */
object Sample : ImportSource {
    private fun card(project: String, title: String, priority: String, status: String) =
        "\uFEFF---\r\ntype: task\r\ntitle: \"$title\"\r\nproject: $project\r\n" +
            "status: '$status'  # keep\r\npriority: $priority\r\ntags: [сад, task]\r\n" +
            "custom:\r\n  status: open\r\n  label: 🌱\r\n---\r\n" +
            "# $title\n[[Лес/План|Ссылка]] и [[План]]  \r\n"

    private val data = mapOf(
        "Лес/План.md" to card("Лес", "Посадить кедр", "high", "open"),
        "Лес/Полив.md" to card("Лес", "Полить клён", "low", "in-progress"),
        "Лес/Семена.md" to card("Лес", "Купить семена", "medium", "done"),
        "Сад/План.md" to card("Сад", "Собрать яблоки", "medium", "open")
    )
    override fun legacy(path: String) = FileValue(null)
    override fun childrenAt(folder: String) = if (folder.isEmpty()) listOf(Item("Лес", true), Item("Сад", true))
        else data.keys.filter { Paths.parent(it) == folder }.map { Item(it.substringAfterLast('/'), false) }
    override fun load(path: String, binary: Boolean) = data.getValue(path)
}

/** The sample as the apps offer it: its projects are described and Inbox has something to sort out. */
object Example : ImportSource by Sample {
    private val data = mapOf(
        "Лес.md" to "---\ntype: project\nproject: Лес\n---\n# Лес\nЧто посадить и полить этой весной.\n",
        "Сад.md" to "---\ntype: project\nproject: Сад\n---\n# Сад\nУрожай и заготовки.\n",
        "Inbox-7b1f4c52-3f0e-4d8a-9a57-2c6d1e90b3a4.md" to
            "---\ntype: note\nstatus: inbox\n---\nСпросить соседей про саженцы\nОбещали поделиться вишней."
    )
    override fun childrenAt(folder: String) = Sample.childrenAt(folder) +
        if (folder.isEmpty()) data.keys.map { Item(it, false) } else emptyList()
    override fun load(path: String, binary: Boolean) = data[path] ?: Sample.load(path, binary)
}
