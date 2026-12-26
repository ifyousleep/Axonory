plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.metro) apply false
    alias(libs.plugins.detekt)
    id("axonory.boundaries")
    id("axonory.coverage")
    id("axonory.spotless")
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
            "feature/editor/src/commonMain",
            "feature/inbox/src/commonMain",
            "shared/src/commonMain",
            "androidApp/src/main/kotlin",
            "android/designsystem/src/main/kotlin",
            "android/storage/src/main/kotlin",
            "build-logic/src/main/kotlin",
        ),
    )
}
