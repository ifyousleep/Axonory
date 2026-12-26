plugins { alias(libs.plugins.kotlin.multiplatform) }

// The one entrance for both apps. It puts the layers together and adds no rules of its own.
val layers = listOf(":core:domain", ":core:application", ":core:presentation", ":core:data", ":feature:editor", ":feature:inbox")

kotlin {
    jvm()
    macosArm64 {
        binaries.framework {
            baseName = "VaultCore"
            isStatic = true
            // Without the export Swift would see DomainVersion instead of Version.
            for (layer in layers) export(project.dependencies.project(layer))
        }
    }
    sourceSets.commonMain.dependencies { for (layer in layers) api(project(layer)) }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}

// The documented commands name this module only and must still run every test of the core.
for (name in listOf("allTests", "jvmTest", "macosArm64Test")) {
    tasks.named(name) { dependsOn(layers.map { "$it:$name" }) }
}
