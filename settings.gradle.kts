pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Axonory"
include(":core:domain", ":core:application", ":core:presentation", ":core:data", ":core:contract", ":shared", ":androidApp")
