plugins { kotlin("multiplatform") }

// Stores of the screens. MVIKotlin stays inside: neither app sees its types.
kotlin {
    jvm()
    macosArm64()
    compilerOptions { optIn.addAll("kotlin.experimental.ExperimentalObjCRefinement", "com.ifyou.axonory.workflow.RunsCommands") }
    sourceSets.commonMain.dependencies {
        api(project(":core:application"))
        implementation("com.arkivanov.mvikotlin:mvikotlin:4.4.0")
        implementation("com.arkivanov.mvikotlin:mvikotlin-main:4.4.0")
    }
    sourceSets.commonTest.dependencies {
        implementation(kotlin("test"))
        implementation(project(":core:contract"))
    }
}
