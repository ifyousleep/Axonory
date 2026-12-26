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
include(":android:designsystem", ":android:storage")
include(":core:domain", ":core:application", ":core:presentation", ":core:data", ":core:contract", ":shared", ":androidApp")
