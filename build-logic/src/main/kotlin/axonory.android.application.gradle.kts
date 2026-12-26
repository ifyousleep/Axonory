plugins {
    id("com.android.application")
}

android {
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        minSdk = 26
        targetSdk = 37
    }
}

kotlin {
    compilerOptions { allWarningsAsErrors.set(true) }
}
