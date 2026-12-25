plugins {
    kotlin("multiplatform") version "2.5.0" apply false
    id("com.android.application") version "9.4.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}

// Modules keep the direction of the layers, checkBoundaries keeps their edges and those of both apps clean. See docs/architecture.
val layers = mapOf(
    ":core:domain" to emptySet(),
    ":core:application" to setOf(":core:domain"),
    // MVIKotlin runs the stores and stays inside this module.
    ":core:presentation" to setOf(":core:application", "com.arkivanov.mvikotlin:mvikotlin", "com.arkivanov.mvikotlin:mvikotlin-main"),
    ":core:data" to setOf(":core:application"),
    ":shared" to setOf(":core:domain", ":core:application", ":core:presentation", ":core:data"),
    // For tests only. The Mac framework of the contract holds the whole core.
    ":core:contract" to setOf(":core:application", ":shared")
)

// Both apps keep everything that touches the disk in the folder files. The rest works with contracts of the core.
class App(val sources: String, vararg disk: String) {
    val disk = Regex("\\b(WorkingVault|WorkingFiles|PrivateFiles|FolderFiles|${disk.joinToString("|")})\\b")
}
val apps = listOf(
    App("androidApp/src/main/kotlin", "ContentResolver", "contentResolver", "DocumentsContract", "SharedPreferences",
        "getSharedPreferences", "java\\.io", "java\\.nio", "com\\.ifyou\\.axonory\\.(storage|sample)"),
    App("macosApp", "FileManager", "FileHandle", "LocalVault", "contentsOf(File)?", "write\\(to")
)
// The open vault itself behind its contracts.
val bypass = Regex("\\b(own|store|browser)[?!]?\\.vault\\b")
// A second queue would break the order of the only writer.
val queues = Regex("\\bExecutors\\.|\\bDispatchQueue\\(label")
val writers = setOf("androidApp/src/main/kotlin/MainActivity.kt", "macosApp/ui/Writer.swift")

// The shared stores alone run the commands and change what the window shows. An app opens the scenarios of a vault and hands them over.
val commands = Regex("\\b(ChangeStatus|ChangePriority|AssignProject|CreateTask|CreateNote|CreateProject|Triage|Delete|Capture)\\(|" +
    "\\b(BoardController|scenarios)\\b|\\bnotes[?!]*\\.(create|rename)\\(")
val doors = setOf("androidApp/src/main/kotlin/ui/vault/VaultController.kt", "macosApp/ui/vault/VaultController.swift")
// Screens read the state of the window. What changes it is an intent, which a controller sends. The only question is where a project opens.
val orders = Regex("\\beditor\\.session\\.(?!home\\()\\w+\\(|\\beditor\\.session\\.(window|desk)\\b")

val checkBoundaries = tasks.register("checkBoundaries") {
    group = "verification"
    description = "Fails when a layer of the core or a screen reaches for something that belongs to another layer."
    val declared = provider {
        layers.keys.associateWith { path ->
            project(path).configurations.filter { it.name.matches(Regex(".*Main(Api|Implementation|CompileOnly|RuntimeOnly)")) }
                .flatMap { it.dependencies }.map { if (it is ProjectDependency) it.path else "${it.group}:${it.name}" }
                .filter { it != "org.jetbrains.kotlin:kotlin-stdlib" }.toSet()
        }
    }
    val sources = layers.keys.associateWith { path ->
        project(path).fileTree("src") { include("*Main/**/*.kt") }
    }
    val root = rootDir
    val screens = apps.associateWith { fileTree(it.sources) { include("**/*.kt", "**/*.swift"); exclude("files/**", "tests/**", "build/**") } }
    val main = provider {
        project(":androidApp").configurations.filter { it.name in setOf("implementation", "api") }
            .flatMap { it.dependencies }.filterIsInstance<ProjectDependency>().map { it.path }.toSet()
    }
    // Names of files are data, so the storage may have such strings.
    val wordless = setOf(":core:domain", ":core:application", ":core:presentation")
    val words = Regex("\"[^\"\\n]*[а-яёА-ЯЁ]")
    doLast {
        val problems = mutableListOf<String>()
        for ((path, found) in declared.get()) for (extra in found - layers.getValue(path)) problems += "$path must not depend on $extra"
        val classes = mutableMapOf<String, String>()
        for ((path, files) in sources) for (file in files) {
            val common = "/commonMain/" in file.invariantSeparatorsPath
            // Unicode normalization is the only thing the rules need from a platform.
            if (!common && !(path == ":core:domain" && file.name.startsWith("Unicode."))) problems += "$path must not have platform code: ${file.name}"
            if (!common) continue
            if (path in wordless && file.readText().contains(words)) problems += "$path must not have texts for the user: ${file.name}"
            // Two such files make one JVM class, which breaks the Android build.
            val name = file.useLines { it.first() }.removePrefix("package ") + "." + file.name
            classes.put(name, path)?.let { problems += "$name exists in $it and $path" }
        }
        for (extra in main.get() - ":shared") problems += ":androidApp must not depend on $extra"
        fun lines(file: File, visit: (place: String, code: String) -> Unit) {
            val name = file.relativeTo(root).invariantSeparatorsPath
            file.readLines().forEachIndexed { i, line -> visit("$name:${i + 1}", line.substringBefore("//")) }
        }
        for ((app, files) in screens) {
            if (files.isEmpty) problems += "${app.sources} has no sources, so nothing is checked"
            for (file in files) lines(file) { place, code ->
                (app.disk.find(code) ?: bypass.find(code))?.let { problems += "$place must leave ${it.value} to the folder files" }
                orders.find(code)?.let { problems += "$place must ask a controller instead of ${it.value}" }
                val file = place.substringBeforeLast(':')
                if (file !in doors) commands.find(code)?.let { problems += "$place must send an intent instead of ${it.value}" }
                if (file !in writers && queues.containsMatchIn(code)) problems += "$place must not have a queue of its own"
            }
        }
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }
}

subprojects { tasks.matching { it.name == "check" }.configureEach { dependsOn(checkBoundaries) } }
