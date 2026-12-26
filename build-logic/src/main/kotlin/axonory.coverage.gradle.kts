import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoReport

private val coveredModules = setOf(
    ":core:domain",
    ":core:application",
    ":core:presentation",
    ":core:data",
    ":feature:editor",
    ":feature:inbox",
    ":shared",
)

// Collect coverage only on request, leaving regular JVM and native tests unchanged.
if (providers.gradleProperty("coverage").isPresent) {
    for (path in coveredModules) {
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
