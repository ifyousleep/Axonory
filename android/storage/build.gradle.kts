plugins {
    id("axonory.android.library")
}

android {
    namespace = "com.ifyou.axonory.android.storage"
}

dependencies {
    api(project(":core:data"))
    testImplementation(libs.junit)
}
