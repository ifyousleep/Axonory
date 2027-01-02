pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
if (!JavaVersion.current().isCompatibleWith(JavaVersion.VERSION_21)) {
    throw GradleException(
        "Axonory requires JDK 21 or newer to run Gradle (current: Java ${JavaVersion.current()}). " +
            "Set JAVA_HOME to JDK 21+ or Android Studio's bundled JBR.",
    )
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Axonory"
include(":core:crypto", ":core:drive")
include(":feature:editor", ":feature:inbox")
include(":android:designsystem", ":android:storage")
include(":core:domain", ":core:application", ":core:presentation", ":core:data", ":core:contract", ":shared", ":androidApp")
