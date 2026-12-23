plugins { kotlin("multiplatform") }

kotlin {
    jvm()
    macosArm64 {
        binaries.framework {
            baseName = "VaultCore"
            isStatic = true
        }
    }
    sourceSets.commonTest.dependencies { implementation(kotlin("test")) }
}
