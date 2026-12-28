package com.ifyou.axonory.contract

import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths

/** An invented project as people keep one in Obsidian: folders by month, cards that link to each other in every form,
 * properties that the app does not know, and names in two languages. Every line end and every odd space is a part of the test. */
object ObsidianProject : ImportSource {
    const val NAME = "Кедр"
    const val PLAN = "Projects/Кедр/2026/12/task-plan.md"
    const val ROOTS = "Projects/Кедр/2026/12/task-корни-й.md"
    const val SOIL = "Projects/Кедр/2026/11/task-soil.md"
    const val WATER = "Projects/Кедр/2026/12/task-water.md"
    const val CLOSED = "Projects/Кедр/2026/11/task-closed.md"
    const val NOTES = "Projects/Кедр/architecture.md"
    const val KNOWLEDGE = "Knowledge/полив.md"
    const val BARE = "Knowledge/без свойств.md"
    const val ENTRY = "Inbox/мысль.md"

    private fun card(title: String, status: String, priority: String?, body: String) = """
        |---
        |type: task
        |title: "$title"
        |project: Кедр
        |status: $status${priority?.let { "\n|priority: $it" }.orEmpty()}
        |created: 2026-12-01
        |tags: [лес, task]
        |related:
        |  - "[[$KNOWLEDGE|Полив]]"
        |estimate: { hours: 3, sure: no }   # как в Obsidian
        |---
        |# $title
        |
        |$body
    """.trimMargin()

    val files: Map<String, String> = mapOf(
        "Projects/Кедр/spec.md" to
            "---\ntype: project\ntitle: \"Кедровый лес\"\nproject: Кедр\nstatus: active\naliases: [лес, Cedar]\n---\n# Кедровый лес\n\n" +
            "[[Projects/Кедр/2026/12/backlog|План декабря]]\n",
        NOTES to "---\ntype: note\nproject: Кедр\nstatus: filed\n---\n# Решения\n\n## ADR 1\n\nСажаем рядами.\n",
        "Projects/Кедр/2026/12/backlog.md" to
            "---\ntype: backlog\nproject: Кедр\nperiod: 2026-12\n---\n# Декабрь\n\n1. [[Projects/Кедр/2026/12/task-plan|План]]\n" +
            "2. ~~[[task-closed]]~~\n",
        PLAN to card(
            "План посадки 🌲",
            "in-progress",
            "P0",
            """
            |## Что связано
            |
            |- [[Projects/Кедр/2026/12/task-корни-й|Корни]] и [[task-soil#Состав почвы|состав]]
            |- [Решения](../../architecture.md#adr-1), [[../../architecture]], [[Projects/Кедр/architecture.md]]
            |- [Полив](/Knowledge/%D0%BF%D0%BE%D0%BB%D0%B8%D0%B2.md), [[без свойств]], [[мысль]]
            |- [[task-удалена|Удалённая]], [[README]], ![[схема.png]], [сайт](https://example.invalid/кедр)
            |- [[#Приёмка]], [[task-soil#Нет такого]], [[task-soil#^абзац]]
            |
            |`[[task-water]]` и \[[task-water]] — просто текст.
            |
            |${"Строка описания, чтобы текст был длиннее экрана.\n|\n|".repeat(60)}## Приёмка
            |
            |- [ ] Дойти до [[task-water|конца]]
            |
            """.trimMargin(),
        ),
        ROOTS to card("Корни: й и ё", "open", "P1", "[[task-plan|Назад к плану]] и [[task-soil]]\n").replace("\n", "\r\n"),
        SOIL to card("Почва", "blocked", "P2", "Ждём анализ.\n\n## Состав почвы\n\nПесок. [[task-корни-й]]\n"),
        WATER to card("Полив", "open", "P3", "[[полив]]  \n"),
        "Projects/Кедр/2026/12/task-quiet.md" to card("Без приоритета", "open", null, "Когда-нибудь.\n"),
        CLOSED to card("Готово", "done", "P0", "Сделано.\n"),
        KNOWLEDGE to "---\ntype: knowledge\ntags:\n  - вода\n---\n# Полив\n\nРаз в неделю.\n",
        BARE to "Просто текст, [[task-plan]].\n",
        "README.md" to "# Первый\n",
        "Knowledge/README.md" to "# Второй\n",
        ENTRY to "---\ntype: note\nstatus: inbox\nsource: телефон\n---\nКупить лопату\n\nИ перчатки.\n",
        "Projects/Кедр/схема.png" to "iVBORw0KGgo=",
    )

    override fun legacy(path: String) = FileValue(null)
    override fun childrenAt(folder: String): List<Item> {
        val inside = files.keys.filter { folder.isEmpty() || it.startsWith("$folder/") }
            .map { it.removePrefix("$folder/").substringBefore('/') to (Paths.parent(it) != folder) }
        return inside.distinct().map { (name, directory) -> Item(name, directory) }
    }
    override fun load(path: String, binary: Boolean) = files.getValue(path)
}
