plugins { alias(libs.plugins.kotlin.multiplatform) }

dependencyLocking { lockAllConfigurations() }

kotlin {
    jvm()
    compilerOptions { optIn.add("kotlin.experimental.ExperimentalObjCRefinement") }
    sourceSets {
        // The real transport port, read in place. The model implements it and does not change it.
        commonMain {
            kotlin.srcDir("../../core/application/src/commonMain/kotlin/com/ifyou/axonory/sync")
            kotlin.exclude("Reconciliation.kt")
        }
        jvmMain.dependencies {
            implementation("com.google.crypto.tink:tink-android:1.24.0")
        }
        jvmTest.dependencies {
            implementation(kotlin("test-junit"))
            implementation(libs.junit)
            implementation("com.google.code.gson:gson:2.14.0")
            implementation("org.conscrypt:conscrypt-openjdk-uber:2.10.0")
        }
    }
}

tasks.withType<Test>().configureEach {
    val root = layout.projectDirectory
    systemProperty("bridge", System.getenv("E2EE_BRIDGE") ?: root.file("build/swift/release/bridge").asFile.path)
    systemProperty("vectors", root.dir("build/vectors").asFile.path)
    systemProperty("fixtures", root.dir("fixtures").asFile.path)
    // With -Pconscrypt Tink takes X25519, Ed25519 and AES from Conscrypt, as it does on a phone.
    systemProperty("conscrypt", providers.gradleProperty("conscrypt").isPresent)
    systemProperty("record", providers.gradleProperty("record").isPresent)
    // The Swift program and the vectors are inputs that Gradle does not see, so a result is never reused.
    outputs.upToDateWhen { false }
    maxParallelForks = 2
    testLogging {
        events("failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
