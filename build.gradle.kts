import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoReport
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

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.metro) apply false
    alias(libs.plugins.detekt)
}

detekt {
    buildUponDefaultConfig = true
    parallel = true
    config.setFrom(files("config/detekt/detekt.yml"))
    source.setFrom(
        files(
            "core/domain/src/commonMain",
            "core/domain/src/jvmMain",
            "core/domain/src/macosArm64Main",
            "core/application/src/commonMain",
            "core/presentation/src/commonMain",
            "core/data/src/commonMain",
            "shared/src/commonMain",
            "androidApp/src/main/kotlin",
            "android/designsystem/src/main/kotlin",
            "android/storage/src/main/kotlin",
        )
    )
}

// Modules keep the direction of the layers, checkBoundaries keeps their edges and those of both apps clean. See docs/ARCHITECTURE.md.
val adapterDependencies = mapOf(
    ":androidApp" to setOf(":shared", ":android:storage", ":android:designsystem"),
    ":android:storage" to setOf(":core:data"),
    ":android:designsystem" to emptySet(),
)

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

abstract class CheckBoundariesTask : DefaultTask() {
    @get:Input abstract val rootPath: Property<String>
    @get:Input abstract val allowedLayers: MapProperty<String, Set<String>>
    @get:Input abstract val declaredDependencies: MapProperty<String, Set<String>>
    @get:Input abstract val appSourcesMissing: SetProperty<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val coreSources: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val androidScreenSources: ConfigurableFileCollection
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val macosScreenSources: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val root = File(rootPath.get())
        val layerMap = allowedLayers.get()
        val problems = mutableListOf<String>()

        for ((path, found) in declaredDependencies.get()) {
            for (extra in found - layerMap.getValue(path)) {
                problems += "$path must not depend on $extra"
            }
        }

        val wordless = setOf(":core:domain", ":core:application", ":core:presentation")
        val words = Regex("\"[^\"\\n]*[а-яёА-ЯЁ]")
        val classes = mutableMapOf<String, String>()
        for (file in coreSources.files) {
            val invariant = file.invariantSeparatorsPath
            val rel = file.relativeTo(root).invariantSeparatorsPath
            val modulePath = ":" + rel.substringBefore("/src/").replace("/", ":")
            val common = "/commonMain/" in invariant
            // Unicode normalization is the only thing the rules need from a platform.
            if (!common && !(modulePath == ":core:domain" && file.name.startsWith("Unicode."))) {
                problems += "$modulePath must not have platform code: ${file.name}"
            }
            if (!common) continue
            if (modulePath in wordless && file.readText().contains(words)) {
                problems += "$modulePath must not have texts for the user: ${file.name}"
            }
            // Two such files make one JVM class, which breaks the Android build.
            val name = file.useLines { it.first() }.removePrefix("package ") + "." + file.name
            classes.put(name, modulePath)?.let { problems += "$name exists in $it and $modulePath" }
        }

        for (missing in appSourcesMissing.get()) {
            problems += "$missing has no sources, so nothing is checked"
        }

        val bypass = Regex("\\b(own|store|browser)[?!]?\\.vault\\b")
        val queues = Regex("\\bExecutors\\.|\\bDispatchQueue\\(label")
        val writers = setOf("macosApp/ui/Writer.swift")
        val commands = Regex("\\bRunsCommands\\b|\\bnotes[?!]*\\.(create|rename)\\(")
        val orders = Regex("\\beditor\\.session\\.(?!home\\()\\w+\\(|\\beditor\\.session\\.(window|desk)\\b")

        val androidDisk = Regex(
            "\\b(WorkingVault|WorkingFiles|PrivateFiles|FolderFiles|AndroidViewModel|ContentResolver|contentResolver|" +
                "DocumentsContract|SharedPreferences|getSharedPreferences|java\\.io|java\\.nio|com\\.ifyou\\.axonory\\.(storage|sample))\\b"
        )
        val macosDisk = Regex(
            "\\b(WorkingVault|WorkingFiles|PrivateFiles|FolderFiles|FileManager|FileHandle|LocalVault|contentsOf(File)?|write\\(to)\\b"
        )

        fun scan(files: Set<File>, disk: Regex) {
            for (file in files) {
                val rel = file.relativeTo(root).invariantSeparatorsPath
                file.readLines().forEachIndexed { i, line ->
                    val code = line.substringBefore("//")
                    val place = "$rel:${i + 1}"
                    (disk.find(code) ?: bypass.find(code))?.let { problems += "$place must leave ${it.value} to the folder files" }
                    orders.find(code)?.let { problems += "$place must ask a controller instead of ${it.value}" }
                    commands.find(code)?.let { problems += "$place must send an intent instead of ${it.value}" }
                    if (rel !in writers && queues.containsMatchIn(code)) problems += "$place must not have a queue of its own"
                }
            }
        }

        scan(androidScreenSources.files, androidDisk)
        scan(macosScreenSources.files, macosDisk)

        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }
}

val androidScreens = fileTree("androidApp/src/main/kotlin") {
    include("**/*.kt", "**/*.swift")
    exclude("**/files/**", "tests/**", "build/**", "Package.swift")
}
val macosScreens = fileTree("macosApp") {
    exclude(".build/**", ".swiftpm/**")
    include("**/*.kt", "**/*.swift")
    exclude("**/files/**", "tests/**", "build/**", "Package.swift")
}

val checkBoundaries = tasks.register<CheckBoundariesTask>("checkBoundaries") {
    group = "verification"
    description = "Fails when a layer of the core or a screen reaches for something that belongs to another layer."
    rootPath.set(rootDir.absolutePath)
    allowedLayers.set(layers + adapterDependencies)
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
        }
    )
    appSourcesMissing.set(
        provider {
            buildSet {
                if (androidScreens.isEmpty) add("androidApp/src/main/kotlin")
                if (macosScreens.isEmpty) add("macosApp")
            }
        }
    )
    for (path in layers.keys) {
        coreSources.from(project(path).fileTree("src") { include("*Main/**/*.kt") })
    }
    androidScreenSources.from(androidScreens, fileTree("android/designsystem/src/main/kotlin") { include("**/*.kt") })
    macosScreenSources.from(macosScreens)
}

subprojects { tasks.matching { it.name == "check" }.configureEach { dependsOn(checkBoundaries) } }

// Collect coverage only on request, leaving regular JVM and native tests unchanged.
if (providers.gradleProperty("coverage").isPresent) {
    for (path in layers.keys - ":core:contract") {
        project(path) {
            apply(plugin = "jacoco")
            extensions.configure<JacocoPluginExtension> { toolVersion = "0.8.14" }
            tasks.register<JacocoReport>("coreCoverage") {
                dependsOn("jvmTest")
                executionData(layout.buildDirectory.file("jacoco/jvmTest.exec"))
                classDirectories.from(layout.buildDirectory.dir("classes/kotlin/jvm/main"))
                sourceDirectories.from(file("src/commonMain/kotlin"), file("src/jvmMain/kotlin"))
                reports {
                    xml.required.set(true)
                    html.required.set(true)
                }
            }
        }
    }
}
