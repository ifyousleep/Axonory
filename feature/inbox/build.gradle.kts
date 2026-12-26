plugins { id("axonory.kmp.library") }

kotlin {
    explicitApi()
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()
    sourceSets.commonMain.dependencies { api(project(":core:application")) }
}
