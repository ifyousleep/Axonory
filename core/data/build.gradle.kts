plugins { id("axonory.kmp.library") }

kotlin {
    compilerOptions { optIn.add("com.ifyou.axonory.workflow.RunsCommands") }
    sourceSets.commonMain.dependencies { api(project(":core:application")) }
    sourceSets.commonTest.dependencies { implementation(project(":core:contract")) }
}
