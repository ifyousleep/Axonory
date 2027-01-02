import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

// Modules keep the direction of the layers, checkBoundaries keeps their edges and those of both apps clean. See docs/ARCHITECTURE.md.
private val adapterDependencies = mapOf(
    ":androidApp" to setOf(":shared", ":android:storage", ":android:designsystem"),
    ":android:storage" to setOf(":core:data"),
    ":android:designsystem" to emptySet(),
)

private val layers = mapOf(
    ":core:domain" to emptySet(),
    ":core:application" to setOf(":core:domain"),
    // MVIKotlin runs the stores and stays inside this module. The window knows no feature by name.
    ":core:presentation" to setOf(":core:application", "com.arkivanov.mvikotlin:mvikotlin", "com.arkivanov.mvikotlin:mvikotlin-main"),
    ":core:data" to setOf(":core:application"),
    // The object format names no transport and no vault, so a reviewer can read it alone.
    ":core:crypto" to setOf("com.google.crypto.tink:tink-android"),
    ":core:drive" to setOf(
        ":core:application",
        "org.jetbrains.kotlinx:kotlinx-serialization-json",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core",
        "io.ktor:ktor-client-core",
        "io.ktor:ktor-client-okhttp",
        "io.ktor:ktor-client-darwin",
    ),
    ":feature:editor" to setOf(":core:application"),
    ":feature:inbox" to setOf(":core:presentation"),
    ":shared" to setOf(
        ":core:domain",
        ":core:application",
        ":core:presentation",
        ":core:data",
        ":core:crypto",
        ":core:drive",
        ":feature:editor",
        ":feature:inbox",
    ),
    // For tests only. The Mac framework of the contract holds the whole core.
    ":core:contract" to setOf(":core:application", ":shared", "com.arkivanov.mvikotlin:mvikotlin"),
)

abstract class CheckBoundariesTask : DefaultTask() {
    @get:Input abstract val rootPath: Property<String>

    @get:Input abstract val allowedLayers: MapProperty<String, Set<String>>

    @get:Input abstract val declaredDependencies: MapProperty<String, Set<String>>

    @get:Input abstract val unregisteredModules: SetProperty<String>

    @get:Input abstract val appSourcesMissing: SetProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val coreSources: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val androidScreenSources: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val macosScreenSources: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val problems = unregisteredModules.get().map { "$it has no boundary policy" } +
            cycles() +
            edges() +
            coreProblems() +
            appSourcesMissing.get().map { "$it has no sources, so nothing is checked" } +
            screenProblems(androidScreenSources.files, androidDisk) +
            screenProblems(macosScreenSources.files, macosDisk)
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }

    /** A cycle in the allowlist would permit mutual dependencies before both edges are used. */
    private fun cycles(): List<String> {
        val policy = allowedLayers.get()
        val problems = mutableListOf<String>()
        val checked = mutableSetOf<String>()
        fun follow(path: String, parents: List<String>) {
            if (path in parents) {
                problems += "Cyclic module policy: " + (parents + path).joinToString(" -> ")
            } else if (checked.add(path)) {
                policy.getValue(path).filter { it in policy }.forEach { follow(it, parents + path) }
            }
        }
        for (path in policy.keys) follow(path, emptyList())
        return problems
    }

    private fun edges() = declaredDependencies.get().flatMap { (path, found) ->
        (found - allowedLayers.get().getValue(path)).map { "$path must not depend on $it" }
    }

    private fun coreProblems(): List<String> {
        val classes = mutableMapOf<String, String>()
        return coreSources.files.flatMap { file ->
            val rel = file.relativeTo(File(rootPath.get())).invariantSeparatorsPath
            val module = ":" + rel.substringBefore("/src/").replace("/", ":")
            if ("/commonMain/" in file.invariantSeparatorsPath) {
                // Two such files make one JVM class, which breaks the Android build.
                val pkg = file.useLines { lines ->
                    lines.firstOrNull { it.trimStart().startsWith("package ") }?.trimStart()?.removePrefix("package ")?.trim()
                }.orEmpty()
                val name = "$pkg.${file.name}"
                val twin = classes.put(name, module)?.let { "$name exists in $it and $module" }
                commonProblems(module, rel, file.readText()) + listOfNotNull(twin)
            } else {
                // Unicode normalization is the only domain platform code. Drive may only host HTTP engine adapters, crypto only Tink.
                val allowed = (
                    module == ":core:drive" &&
                        (file.name.startsWith("DriveHttpEngine.") || file.name.startsWith("DriveSecureRandom."))
                    ) ||
                    (module == ":core:crypto" && file.name.startsWith("TinkPrimitives.")) ||
                    (module == ":core:domain" && file.name.startsWith("Unicode."))
                if (allowed) emptyList() else listOf("$module must not have platform code: ${file.name}")
            }
        }
    }

    private fun commonProblems(module: String, rel: String, source: String) = listOfNotNull(
        platformImport.find(source)?.let { "$rel has a platform import: ${it.value.trim()}" },
        literal.findAll(source.replace(compilerMessage, ""))
            .firstOrNull { module in wordless && phrase.containsMatchIn(it.groupValues[1]) }
            ?.let { "$rel must leave its texts to the resources: ${it.value}" },
    )

    private fun screenProblems(files: Set<File>, disk: Regex) = files.flatMap { file ->
        val rel = file.relativeTo(File(rootPath.get())).invariantSeparatorsPath
        file.readLines().flatMapIndexed { i, line ->
            val code = line.substringBefore("//")
            listOfNotNull(
                (disk.find(code) ?: bypass.find(code))?.let { "leave ${it.value} to the folder files" },
                orders.find(code)?.let { "ask a controller instead of ${it.value}" },
                commands.find(code)?.let { "send an intent instead of ${it.value}" },
                queues.find(code)?.takeIf { rel !in writers }?.let { "not have a queue of its own" },
            ).map { "$rel:${i + 1} must $it" }
        }
    }

    private companion object {
        val wordless = setOf(":core:domain", ":core:application", ":core:presentation", ":feature:editor", ":feature:inbox")

        // A phrase in any language belongs to the resources of :shared or of an app. Identifiers and formats have no spaces.
        val literal = Regex(""""((?:\\.|[^"\\\n])*)"""")
        val phrase = Regex("""\p{L}{2,}[,;:]? \p{L}{2,}|\p{IsCyrillic}""")
        val compilerMessage = Regex("""@(?:RequiresOptIn|Deprecated)\([^)]*\)""")
        val platformImport = Regex("""(?m)^\s*import\s+(androidx?|java|javax|platform|kotlinx\.cinterop)\.""")

        val bypass = Regex("""\b(own|store|browser)[?!]?\.vault\b""")
        val queues = Regex("""\bExecutors\.|\bDispatchQueue\(label""")
        val writers = setOf("macosApp/Sources/Axonory/ui/Writer.swift")
        val commands = Regex("""\b(RunsCommands|FeatureModule)\b|\bnotes[?!]*\.(create|rename)\(""")
        val orders = Regex("""\beditor\.session\.(?!home\()\w+\(|\beditor\.session\.(window|desk)\b""")
        val androidDisk = Regex(
            """\b(WorkingVault|WorkingFiles|PrivateFiles|FolderFiles|AndroidViewModel|ContentResolver|contentResolver|""" +
                """DocumentsContract|SharedPreferences|getSharedPreferences|java\.io|java\.nio|""" +
                """com\.ifyou\.axonory\.(storage|sample|android\.storage))\b""",
        )
        val macosDisk = Regex(
            """\b(WorkingVault|WorkingFiles|PrivateFiles|FolderFiles|FileManager|FileHandle|LocalVault|contentsOf(File)?|write\(to)\b""",
        )
    }
}

val androidScreens = fileTree("androidApp/src/main/kotlin") {
    include("**/*.kt")
    exclude("**/files/**")
}
val macosScreens = fileTree("macosApp/Sources/Axonory") {
    include("**/*.swift")
    exclude("**/files/**")
}

val checkBoundaries = tasks.register<CheckBoundariesTask>("checkBoundaries") {
    group = "verification"
    description = "Fails when a layer of the core or a screen reaches for something that belongs to another layer."
    rootPath.set(rootDir.absolutePath)
    allowedLayers.set(layers + adapterDependencies)
    unregisteredModules.set(
        rootProject.subprojects.filter { it.childProjects.isEmpty() }.map { it.path }.toSet() -
            layers.keys - adapterDependencies.keys,
    )
    declaredDependencies.set(
        provider {
            val adapters = adapterDependencies.keys.associateWith { path ->
                project(path).configurations
                    .filter { it.name in setOf("api", "implementation", "compileOnly", "runtimeOnly") }
                    .flatMap { it.dependencies }
                    .filterIsInstance<ProjectDependency>()
                    .map { it.path }
                    .toSet()
            }
            adapters + layers.keys.associateWith { path ->
                project(path).configurations
                    .filter { it.name.matches(Regex(".*Main(Api|Implementation|CompileOnly|RuntimeOnly)")) }
                    .flatMap { it.dependencies }
                    .map { if (it is ProjectDependency) it.path else "${it.group}:${it.name}" }
                    .filter { it != "org.jetbrains.kotlin:kotlin-stdlib" }
                    .toSet()
            }
        },
    )
    appSourcesMissing.set(
        provider {
            buildSet {
                if (androidScreens.isEmpty) add("androidApp/src/main/kotlin")
                if (macosScreens.isEmpty) add("macosApp")
            }
        },
    )
    for (path in layers.keys) {
        coreSources.from(project(path).fileTree("src") { include("*Main/**/*.kt") })
    }
    androidScreenSources.from(androidScreens, fileTree("android/designsystem/src/main/kotlin") { include("**/*.kt") })
    macosScreenSources.from(macosScreens)
}

subprojects { tasks.matching { it.name == "check" }.configureEach { dependsOn(checkBoundaries) } }
