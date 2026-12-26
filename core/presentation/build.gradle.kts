plugins { id("axonory.kmp.library") }

// Stores of the screens. MVIKotlin stays inside: neither app sees its types.
kotlin {
    compilerOptions { optIn.add("com.ifyou.axonory.workflow.RunsCommands") }
    sourceSets.commonMain.dependencies {
        api(project(":core:application"))
        api(project(":feature:inbox"))
        implementation(libs.mvikotlin)
        implementation(libs.mvikotlin.main)
    }
    sourceSets.commonTest.dependencies { implementation(project(":core:contract")) }
}
