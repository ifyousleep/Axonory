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
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "com.ifyou.axonory.Benchmark"
    }
    // Measurements only: a debuggable app runs several times slower than the one that people use. See bench.sh.
    if (providers.gradleProperty("bench").isPresent) buildTypes.getByName("debug").isDebuggable = false
    // Signing needs a key of the owner, so this build comes out unsigned.
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
    }
    buildFeatures { compose = true }
    testOptions.unitTests.isIncludeAndroidResources = true // for the tests of the screens
    sourceSets["main"].assets.directories += "../fixtures"
}

dependencies {
    implementation(project(":shared"))
    testImplementation(project(":core:contract"))
    androidTestImplementation(project(":core:contract"))
    testImplementation("junit:junit:4.13.2")
    // Screens are tested without a device: a run on a phone would remove the installed app with its vaults.
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.12.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.12.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.5.0")
}
