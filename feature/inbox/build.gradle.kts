plugins { id("axonory.kmp.library") }

// A feature rests on the window and never the other way round. See docs/adr/0003-feature-contracts.md.
kotlin {
    explicitApi()
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()
    compilerOptions { optIn.add("com.ifyou.axonory.presentation.FeatureModule") }
    sourceSets.commonMain.dependencies { api(project(":core:presentation")) }
    sourceSets.commonTest.dependencies { implementation(project(":core:contract")) }
}
