plugins { kotlin("multiplatform") }

kotlin {
    jvm()
    macosArm64()
    compilerOptions { optIn.add("kotlin.experimental.ExperimentalObjCRefinement") }
    sourceSets.commonMain.dependencies { api(project(":core:application")) }
    sourceSets.commonTest.dependencies {
        implementation(kotlin("test"))
        implementation(project(":core:contract"))
    }
}
