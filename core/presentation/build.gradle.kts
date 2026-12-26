plugins { id("axonory.kmp.library") }

// Stores of the screens. MVIKotlin stays inside: neither app sees its types.
kotlin {
    compilerOptions { optIn.addAll("com.ifyou.axonory.workflow.RunsCommands", "com.ifyou.axonory.presentation.FeatureModule") }
    sourceSets.commonMain.dependencies {
        api(project(":core:application"))
        implementation(libs.mvikotlin)
        implementation(libs.mvikotlin.main)
    }
    sourceSets.commonTest.dependencies { implementation(project(":core:contract")) }
}
