plugins { id("axonory.kmp.library") }

kotlin {
    sourceSets.commonMain.dependencies { api(project(":core:application")) }
}
