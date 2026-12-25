plugins { id("axonory.kmp.library") }

kotlin {
    compilerOptions { optIn.add("com.ifyou.axonory.workflow.RunsCommands") }
    sourceSets.commonMain.dependencies { api(project(":core:domain")) }
    sourceSets.commonTest.dependencies { implementation(project(":core:contract")) }
}
