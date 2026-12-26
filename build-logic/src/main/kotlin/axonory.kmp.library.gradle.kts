plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("axonory.detekt")
}

kotlin {
    jvm()
    macosArm64()
    compilerOptions {
        allWarningsAsErrors.set(true)
        optIn.add("kotlin.experimental.ExperimentalObjCRefinement")
    }
    sourceSets.commonTest.dependencies {
        implementation(kotlin("test"))
    }
}
