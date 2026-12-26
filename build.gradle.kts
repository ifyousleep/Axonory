plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.metro) apply false
    id("axonory.detekt")
    id("axonory.boundaries")
    id("axonory.coverage")
    id("axonory.spotless")
}

detekt {
    source.setFrom(
        fileTree(rootDir) {
            include("**/src/macos*/**/*.kt", "**/src/native*/**/*.kt", "build-logic/src/**/*.kt", "build-logic/src/**/*.kts")
            exclude("**/build/**")
        },
    )
}

// A leaf without the convention must fail verification, even if other modules registered their tasks.
tasks.register("detektTyped") {
    group = "verification"
    dependsOn(subprojects.filter { it.childProjects.isEmpty() }.map { "${it.path}:detektCompilation" })
}
