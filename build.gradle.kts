plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

buildscript {
    dependencies {
        // Pins the Kotlin compiler used by the Android plugin to the Compose compiler version.
        classpath(libs.kotlin.gradle.plugin)
    }
}
