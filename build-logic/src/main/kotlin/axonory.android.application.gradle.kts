plugins {
    id("com.android.application")
    id("axonory.detekt")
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

// AGP exposes the screenshot suite as a source set but not a nested variant.
tasks.register<dev.detekt.gradle.Detekt>("detektDebugScreenshotTest") {
    val compile = tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile>("compileDebugScreenshotTestKotlin")
    setSource(fileTree("src/screenshotTest") { include("**/*.kt") })
    apiVersion.set(compile.flatMap { it.compilerOptions.apiVersion }.map { it.version })
    languageVersion.set(compile.flatMap { it.compilerOptions.languageVersion }.map { it.version })
    noJdk.set(compile.flatMap { it.compilerOptions.noJdk })
    libraries.from(compile.map { it.libraries })
    friendPaths.from(compile.map { it.friendPaths })
    jvmTarget.set(compile.flatMap { it.compilerOptions.jvmTarget }.map { it.target })
    freeCompilerArgs.set(compile.flatMap { it.compilerOptions.freeCompilerArgs })
    optIn.set(compile.flatMap { it.compilerOptions.optIn })
}
