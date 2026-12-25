plugins { alias(libs.plugins.kotlin.multiplatform) }

// Stores of the screens. MVIKotlin stays inside: neither app sees its types.
kotlin {
    jvm()
    macosArm64()
    compilerOptions { optIn.addAll("kotlin.experimental.ExperimentalObjCRefinement", "com.ifyou.axonory.workflow.RunsCommands") }
    sourceSets.commonMain.dependencies {
        api(project(":core:application"))
        implementation(libs.mvikotlin)
        implementation(libs.mvikotlin.main)
    }
    sourceSets.commonTest.dependencies {
        implementation(kotlin("test"))
        implementation(project(":core:contract"))
    }
}
