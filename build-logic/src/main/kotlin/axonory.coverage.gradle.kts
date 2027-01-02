import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

// Whole percentage points, rounded down from each module's own JVM line coverage.
private val minimumLines = mapOf(
    ":core:domain" to 99,
    ":core:application" to 83,
    ":core:presentation" to 94,
    ":core:data" to 97,
    ":core:crypto" to 97,
    ":feature:editor" to 81,
    ":feature:inbox" to 100,
    ":shared" to 57,
)

// Collect coverage only on request, leaving regular JVM and native tests unchanged.
if (providers.gradleProperty("coverage").isPresent) {
    for ((path, percent) in minimumLines) {
        project(path) {
            apply(plugin = "jacoco")
            extensions.configure<JacocoPluginExtension> { toolVersion = "0.8.16" }
            val report = tasks.register<JacocoReport>("coreCoverage") {
                dependsOn("jvmTest")
                executionData(layout.buildDirectory.file("jacoco/jvmTest.exec"))
                classDirectories.from(layout.buildDirectory.dir("classes/kotlin/jvm/main"))
                sourceDirectories.from(file("src/commonMain/kotlin"), file("src/jvmMain/kotlin"))
                reports {
                    xml.required.set(true)
                    html.required.set(true)
                }
            }
            tasks.register<JacocoCoverageVerification>("verifyCoreCoverage") {
                group = "verification"
                dependsOn(report)
                classDirectories.from(report.map { it.classDirectories })
                executionData.from(report.map { it.executionData })
                violationRules {
                    rule {
                        limit {
                            counter = "LINE"
                            value = "COVEREDRATIO"
                            minimum = percent.toBigDecimal().movePointLeft(2)
                        }
                    }
                }
            }
        }
    }
}
