plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.ifyou.axonory.storage"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 26 }
}

dependencies {
    api(project(":core:data"))
}
