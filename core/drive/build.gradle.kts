plugins { id("axonory.kmp.library") }

kotlin {
    sourceSets.commonMain.dependencies {
        api(project(":core:application"))
        implementation(libs.kotlinx.serialization.json)
        implementation(libs.kotlinx.coroutines.core)
        implementation(libs.ktor.client.core)
    }
    sourceSets.jvmMain.dependencies {
        implementation(libs.ktor.client.okhttp)
    }
    macosArm64 {
        compilations.getByName("main") {
            cinterops {
                create("secrandom") {
                    defFile(project.file("src/nativeInterop/cinterop/secrandom.def"))
                    includeDirs(project.file("src/nativeInterop/cinterop"))
                }
            }
        }
        binaries.all {
            linkerOpts("-framework", "Security")
        }
    }
    sourceSets.macosArm64Main.dependencies {
        implementation(libs.ktor.client.darwin)
    }
    sourceSets.commonTest.dependencies {
        implementation(libs.ktor.server.core)
        implementation(libs.ktor.server.cio)
        implementation(libs.kotlinx.coroutines.core)
    }
}
