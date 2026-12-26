plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.ifyou.axonory.android.storage"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 26 }
}

kotlin {
    explicitApi()
}

dependencies {
    api(project(":core:data"))
}
