plugins { id("axonory.kmp.library") }

// The sync object format of ADR 0010, still Proposed. Common code names no library: Tink implements the primitives here
// for Android and the JVM, and CryptoKit, which has no Kotlin API, implements them in the Mac app.
kotlin {
    sourceSets.jvmMain.dependencies { implementation(libs.tink.android) }
}
