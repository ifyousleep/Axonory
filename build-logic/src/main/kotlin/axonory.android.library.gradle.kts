plugins {
    id("com.android.library")
    id("axonory.detekt")
}

android {
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 26 }
}

kotlin {
    explicitApi()
    compilerOptions { allWarningsAsErrors.set(true) }
}
