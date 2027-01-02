plugins { id("axonory.kmp.library") }

// The one entrance for both apps. It puts the layers together and adds no rules of its own.
val layers =
    listOf(":core:domain", ":core:application", ":core:presentation", ":core:data", ":core:crypto", ":feature:editor", ":feature:inbox")
val drive = ":core:drive"

kotlin {
    macosArm64 {
        binaries.all {
            linkerOpts("-framework", "Security")
        }
        binaries.framework {
            baseName = "VaultCore"
            isStatic = true
            // Without the export Swift would see DomainVersion instead of Version.
            for (layer in layers) export(project.dependencies.project(layer))
            linkerOpts("-framework", "Security")
        }
    }
    sourceSets.commonMain.dependencies {
        for (layer in layers) api(project(layer))
        api(project(drive))
    }
    sourceSets.jvmTest.dependencies { implementation(project(":core:contract")) } // for its invented Drive
}

// The documented commands name this module only and must still run every test of the core.
for (name in listOf("allTests", "jvmTest", "macosArm64Test")) {
    tasks.named(name) {
        dependsOn(layers.map { "$it:$name" })
        dependsOn(":core:drive:$name") // Exercise the experimental adapter without exporting it.
    }
}
