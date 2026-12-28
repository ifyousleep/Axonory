import dev.detekt.gradle.Detekt

plugins { id("dev.detekt") }

detekt {
    buildUponDefaultConfig = true
    parallel = true
    config.setFrom(rootProject.files("config/detekt/detekt.yml"))
}

if (project != rootProject) {
    tasks.register("detektCompilation") {
        group = "verification"
        val names = if (pluginManager.hasPlugin("org.jetbrains.kotlin.multiplatform")) {
            listOf("detektMainJvm", "detektTestJvm")
        } else {
            buildList {
                addAll(listOf("detektDebug", "detektDebugUnitTest", "detektDebugAndroidTest"))
                if (pluginManager.hasPlugin("com.android.application")) add("detektDebugScreenshotTest")
            }
        }
        val analyses = names.map { tasks.named<Detekt>(it) }
        dependsOn(analyses)
        val sources = fileTree("src") {
            include("**/*.kt")
            exclude("macos*/**", "native*/**")
        }
        val analyzedSources = files(analyses.map { task -> task.map { it.source } })
        val missing = sources - analyzedSources
        inputs.files(missing)
        doLast {
            check(missing.isEmpty) { "Kotlin sources missing typed Detekt analysis: ${missing.files}" }
        }
    }

    tasks.withType<Detekt>().configureEach {
        val exceptions = rootProject.file("config/detekt/exceptions/${project.path.drop(1).replace(':', '-')}/$name.xml")
        if (exceptions.isFile) baseline.set(exceptions)
    }
}
