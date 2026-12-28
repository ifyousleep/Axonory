plugins {
    id("axonory.android.library")
    id("axonory.android.compose")
}

android {
    namespace = "com.ifyou.axonory.designsystem"
}

dependencies {
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
}
