package com.ifyou.axonory.contract

import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import kotlin.io.encoding.Base64
import kotlin.random.Random

/** Notes of an invented vault. The same size always gives the same files, so measurements can be repeated.
 * Projects have nested folders, titles repeat, some names are long, a tenth of the notes lies in one flat folder.
 * Its texts share a few dozen words. For the search index every note but those of projects can get [words] different ones
 * from a vocabulary of 40,000. */
class LargeVault(val size: Int, words: Int = 0) : ImportSource {
    private val files = mutableMapOf<String, String>()
    private val folders = mutableMapOf<String, MutableList<Item>>("" to mutableListOf())
    val projects = List((size / 100).coerceIn(3, 200)) { "Проект ${it.toString().padStart(3, '0')}" }

    private fun folder(path: String): MutableList<Item> = folders.getOrPut(path) {
        folder(Paths.parent(path)) += Item(path.substringAfterLast('/'), true)
        mutableListOf()
    }

    private fun add(path: String, text: String) {
        check(files.put(path, text) == null) { path }
        folder(Paths.parent(path)) += Item(path.substringAfterLast('/'), false)
    }

    init {
        val random = Random(size)
        fun some(count: Int) = List(count) { WORDS.random(random) }.joinToString(" ")
        for (name in projects) add("$name/$name.md", "---\ntype: project\nproject: '$name'\n---\n# $name\n\n${some(40)}\n")
        for (i in projects.size until size) {
            val project = projects.random(random)
            val title = some(3).replaceFirstChar(Char::uppercase)
            // A few long texts, many short ones.
            val length = if (i % 100 == 0) 6000 else random.nextInt(20, 300)
            val body = buildString {
                repeat(length / 20 + 1) {
                    append(some(20))
                    append(if (it % 4 == 0) " [[${WORDS.random(random)}-${random.nextInt(size)}|ссылка]]\n" else "\n")
                }
                val own = LinkedHashSet<Int>()
                while (own.size < words) own += random.nextInt(VOCABULARY)
                for (word in own) append("слов").append(word).append(' ')
            }
            val month = "$project/2026/${random.nextInt(9, 13).toString().padStart(2, '0')}"
            when (i % 20) {
                in 0..9 -> add(
                    "$month/задача-$i.md",
                    "---\ntype: task\ntitle: '$title'\nproject: '$project'\nstatus: " +
                        "${listOf("open", "in-progress", "blocked", "done", "done").random(random)}\npriority: P${random.nextInt(1, 4)}\n" +
                        "tags: [${WORDS.random(random)}, task]\ncustom: оставить как есть\n---\n# $title\n\n$body",
                )

                in 10..14 -> add(
                    "$month/$title $i.md",
                    "---\ntype: note\ntitle: '$title'\nproject: '$project'\nstatus: filed\n" +
                        "tags:\n  - ${WORDS.random(random)}\n---\n# $title\n\n$body",
                )

                15 -> add(
                    "Inbox-${random.nextLong().toHexString().take(8)}-0000-4000-8000-${i.toString().padStart(12, '0')}.md",
                    "---\ntype: note\nstatus: inbox\n---\n$body",
                )

                16 -> add(
                    "Очень длинное название папки для проверки путей/Ещё одна вложенная папка с длинным именем/" +
                        "Третий уровень вложенности/$title $i.md",
                    "# $title\n\n$body",
                )

                in 17..18 -> add("Архив/$title $i.md", "# $title\n\n$body")

                else -> add("Записи/${i % 50}/$i.md", body)
            }
        }
        for (i in 0 until size / 100) add("Вложения/$i.bin", Base64.encode(random.nextBytes(20000)))
    }

    override fun childrenAt(folder: String): List<Item> = folders.getValue(folder)
    override fun load(path: String, binary: Boolean) = files.getValue(path)

    /** The files of a visible vault with this identity, by their names in WorkingFiles. They are written past the adapter,
     * because a careful write of every file would take minutes and is not what is measured. */
    fun files(identity: String, digest: (String) -> String): Map<String, String> {
        val memory = Memory(identity, digest)
        check(WorkingVault(memory).initialize(this).status == Status.OK)
        // Half of the notes have been edited before, so the service folder is as full as that of an old vault.
        val old = memory.texts.keys.filter { it.startsWith("/") && it.endsWith(".md") }.sorted().filterIndexed { i, _ -> i % 2 == 0 }
        return memory.texts +
            old.indices.associate { "${it.toString().padStart(8, '0')}-0000-4000-8000-000000000000.0" to "прежний текст $it" }
    }

    val directories get() = folders.keys.filter { it.isNotEmpty() }.sortedBy { it.count { sign -> sign == '/' } }

    private class Memory(override val identity: String, private val sum: (String) -> String) : WorkingFiles {
        val texts = mutableMapOf<String, String>()
        override val visible = true
        override fun mkdir(path: String) = Status.OK
        override fun digest(text: String) = sum(text)
        override fun fetch(name: String) = FileValue(texts[name])
        override fun put(name: String, expected: String?, value: String?): Status {
            if (texts[name] != expected) return Status.CONFLICT
            if (value == null) texts.remove(name) else texts[name] = value
            return Status.OK
        }
    }

    private companion object {
        const val VOCABULARY = 40_000
        val WORDS = (
            "сад лес река яблоко кедр клён полив семена погода дорога письмо книга встреча отчёт план список идея " +
                "черновик ответ вопрос город поезд билет музыка фото рецепт кофе чай утро вечер зима весна лето осень заметка " +
                "сервер запрос экран кнопка список файл папка проверка сборка тест релиз ошибка café naïve 森 🌱"
            ).split(' ')
    }
}
