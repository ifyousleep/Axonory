plugins { kotlin("multiplatform") }

// The one entrance for both apps. It puts the layers together and adds no rules of its own.
val layers = listOf(":core:domain", ":core:application", ":core:data")

kotlin {
    jvm()
    macosArm64 {
        binaries.framework {
            baseName = "VaultCore"
            isStatic = true
            // Without the export Swift would see DomainVersion instead of Version.
            for (layer in layers) export(project(layer))
        }
    }
    sourceSets.commonMain.dependencies { for (layer in layers) api(project(layer)) }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
