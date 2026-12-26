plugins { alias(libs.plugins.kotlin.multiplatform) }

// A compile probe for the common sources, isolated from production targets and ABI dumps.
kotlin {
    iosSimulatorArm64 {
        binaries.framework {
            baseName = "VaultProbe"
            isStatic = true
        }
    }
    compilerOptions {
        optIn.addAll(
            "kotlin.experimental.ExperimentalObjCRefinement",
            "com.ifyou.axonory.presentation.FeatureModule",
            "com.ifyou.axonory.workflow.RunsCommands",
        )
    }
    sourceSets {
        commonMain {
            for (layer in listOf(
                "core/domain",
                "core/application",
                "core/data",
                "core/presentation",
                "feature/editor",
                "feature/inbox",
                "shared",
            )) {
                kotlin.srcDir("../../$layer/src/commonMain/kotlin")
            }
            dependencies {
                implementation(libs.mvikotlin)
                implementation(libs.mvikotlin.main)
            }
        }
        // Both Apple targets normalize names with Foundation.
        named("iosSimulatorArm64Main") {
            kotlin.srcDir("../../core/domain/src/macosArm64Main/kotlin")
        }
    }
}
