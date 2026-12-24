plugins {
    kotlin("multiplatform") version "2.5.0" apply false
    id("com.android.application") version "9.4.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}

// Modules keep the direction of the layers, this task keeps their edges clean. See docs/architecture.
val layers = mapOf(
    ":core:domain" to emptySet(),
    ":core:application" to setOf(":core:domain"),
    ":core:data" to setOf(":core:application"),
    ":shared" to setOf(":core:domain", ":core:application", ":core:data")
)

val checkBoundaries = tasks.register("checkBoundaries") {
    group = "verification"
    description = "Fails when a layer of the core gains a dependency or platform code that it must not have."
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
    // Names of files are data, so the storage may have such strings.
    val wordless = setOf(":core:domain", ":core:application")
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
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }
}

subprojects { tasks.matching { it.name == "check" }.configureEach { dependsOn(checkBoundaries) } }
