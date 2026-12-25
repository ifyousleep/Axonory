plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.ifyou.axonory"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.ifyou.axonory"
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "com.ifyou.axonory.Benchmark"
    }
    // Measurements only: a debuggable app runs several times slower than the one that people use. See bench.sh.
    if (providers.gradleProperty("bench").isPresent) buildTypes.getByName("debug").isDebuggable = false
    buildFeatures { compose = true }
    sourceSets["main"].assets.directories += "../fixtures"
}

dependencies {
    implementation(project(":shared"))
    testImplementation(project(":core:contract"))
    androidTestImplementation(project(":core:contract"))
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.5.0")
}
