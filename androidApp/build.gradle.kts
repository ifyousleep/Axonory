plugins {
    id("axonory.android.application")
    id("axonory.android.compose")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.metro)
}

fun oauthProperty(file: java.io.File, key: String): String? {
    if (!file.isFile) return null
    return file.readLines()
        .map { it.trim() }
        .firstOrNull { it.startsWith("$key=") }
        ?.substringAfter("=")
        ?.trim()
}

val oauthFile = rootProject.file("oauth.properties")
val androidClientOverride = providers.gradleProperty("axonory.drive.androidClientId").orNull
val androidClientFromFile = oauthProperty(oauthFile, "android.clientId")
val androidClientId = when {
    androidClientOverride != null -> androidClientOverride.trim()

    oauthFile.isFile && oauthFile.readLines().any { it.trim().startsWith("android.clientId=") } ->
        androidClientFromFile.orEmpty()

    else -> "763644984812-a6mrho8q7h0mbdr8gcpip3i2ab9e6ua4.apps.googleusercontent.com"
}

android {
    namespace = "com.ifyou.axonory"
    buildFeatures.buildConfig = true
    defaultConfig {
        applicationId = "com.ifyou.axonory"
        versionCode = 1
        versionName = "0.1.0"
        buildConfigField("String", "DRIVE_OAUTH_CLIENT_ID", "\"${androidClientId.replace("\"", "")}\"")
        if (providers.gradleProperty("bench").isPresent) {
            testInstrumentationRunner = "com.ifyou.axonory.Benchmark"
        }
    }
    // Measurements only: a debuggable app runs several times slower than the one that people use. See bench.sh.
    if (providers.gradleProperty("bench").isPresent) buildTypes.getByName("debug").isDebuggable = false
    // Signing needs a key of the owner, so this build comes out unsigned.
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
    }
    testOptions.unitTests.isIncludeAndroidResources = true // for the tests of the screens
    // Compares the previews with the pictures in src/screenshotTestDefaultDebug/reference.
    testOptions.screenshotTests.create("screenshotTest") {
        engineVersion = libs.versions.screenshot.get()
        targetVariants.add("debug")
        dependencies {
            implementation(libs.androidx.compose.ui.tooling)
            implementation(libs.screenshot.validation.api)
        }
    }
    sourceSets["main"].assets.directories += "../fixtures"
}

// The renderer reads numbers of vector icons in the language of the machine: with a decimal comma their lines get thinner.
tasks.withType<Test>().matching { "ScreenshotTest" in it.name }.configureEach {
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    systemProperty("user.timezone", "UTC")
}

// The folder where scripts/sync-exchange.sh passes synthetic objects between Tink and CryptoKit.
providers.gradleProperty("syncExchange").orNull?.let { folder ->
    tasks.withType<Test>().configureEach {
        systemProperty("axonory.syncExchange", folder)
        outputs.upToDateWhen { false }
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    testImplementation(composeBom)
    androidTestImplementation(composeBom)
    implementation(project(":shared"))
    implementation(project(":android:designsystem"))
    implementation(project(":android:storage"))
    testImplementation(project(":core:contract"))
    androidTestImplementation(project(":core:contract"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // Screens are tested without a device: a run on a phone would remove the installed app with its vaults.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.navigationevent.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.metrox.viewmodel.compose)
    implementation(libs.play.services.auth)
}
