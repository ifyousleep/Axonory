plugins { kotlin("multiplatform") }

// For tests only: what every store of notes must do. Neither app depends on it.
kotlin {
    jvm()
    macosArm64 {
        // Tests of the Mac adapters link this framework in place of the real one. It has the same API and the contract.
        binaries.framework {
            baseName = "VaultCore"
            isStatic = true
            for (module in listOf(":core:domain", ":core:application", ":core:data", ":shared")) export(project(module))
        }
    }
    compilerOptions { optIn.add("kotlin.experimental.ExperimentalObjCRefinement") }
    sourceSets.commonMain.dependencies { api(project(":core:application")) }
    sourceSets.macosMain.dependencies { api(project(":shared")) }
}
