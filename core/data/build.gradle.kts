plugins { alias(libs.plugins.kotlin.multiplatform) }

kotlin {
    jvm()
    macosArm64()
    compilerOptions { optIn.addAll("kotlin.experimental.ExperimentalObjCRefinement", "com.ifyou.axonory.workflow.RunsCommands") }
    sourceSets.commonMain.dependencies { api(project(":core:application")) }
    sourceSets.commonTest.dependencies {
        implementation(kotlin("test"))
        implementation(project(":core:contract"))
    }
}
