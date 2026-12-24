plugins { kotlin("multiplatform") }

kotlin {
    jvm()
    macosArm64 {
        binaries.framework {
            baseName = "VaultCore"
            isStatic = true
            // Without the export Swift would see DomainVersion instead of Version.
            export(project(":core:domain"))
        }
    }
    compilerOptions { optIn.add("kotlin.experimental.ExperimentalObjCRefinement") }
    sourceSets.commonMain.dependencies { api(project(":core:domain")) }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
