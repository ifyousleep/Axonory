plugins { id("axonory.kmp.library") }

// For tests only: what every store of notes must do. Neither app depends on it.
kotlin {
    macosArm64 {
        // Tests of the Mac adapters link this framework in place of the real one. It has the same API and the contract.
        binaries.all {
            linkerOpts("-framework", "Security")
        }
        binaries.framework {
            baseName = "VaultCore"
            isStatic = true
            linkerOpts("-framework", "Security")
            for (module in listOf(
                ":core:domain",
                ":core:application",
                ":core:presentation",
                ":core:data",
                ":core:crypto",
                ":feature:editor",
                ":feature:inbox",
                ":shared",
            )) {
                export(project.dependencies.project(module))
            }
        }
    }
    compilerOptions { optIn.add("com.ifyou.axonory.workflow.RunsCommands") }
    // The invented vaults and the measurements also need the files behind a store.
    sourceSets.commonMain.dependencies {
        api(project(":shared"))
        implementation(libs.mvikotlin) // its check of the main thread is off in tests
    }
}
