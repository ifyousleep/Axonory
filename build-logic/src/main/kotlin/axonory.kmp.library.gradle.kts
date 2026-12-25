plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

kotlin {
    jvm()
    macosArm64()
    compilerOptions {
        optIn.add("kotlin.experimental.ExperimentalObjCRefinement")
    }
    sourceSets.commonTest.dependencies {
        implementation(kotlin("test"))
    }
}
