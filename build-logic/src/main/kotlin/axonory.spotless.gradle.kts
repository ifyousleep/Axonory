plugins {
    id("com.diffplug.spotless")
}

spotless {
    kotlin {
        target("**/*.kt")
        targetExclude("**/build/**/*.kt")
        ktlint("1.8.0")
    }
    kotlinGradle {
        target("*.gradle.kts", "build-logic/**/*.gradle.kts", "*/*.gradle.kts", "*/*/*.gradle.kts")
        targetExclude("**/build/**/*.gradle.kts")
        ktlint("1.8.0")
    }
}
