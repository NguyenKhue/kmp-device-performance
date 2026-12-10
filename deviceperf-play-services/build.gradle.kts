import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    `maven-publish`
}

kotlin {
    explicitApi()

    // Android only: Play services exists on no other platform of ours.
    android {
        namespace = "dev.lowtide.deviceperf.playservices"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget = JvmTarget.JVM_11 }
    }

    sourceSets {
        androidMain.dependencies {
            // api, not implementation: the public class implements a core interface, so a caller
            // needs the core types on its own compile classpath.
            api(project(":deviceperf-core"))
            implementation(libs.play.services.deviceperformance)
            implementation(libs.kotlinx.coroutines.play.services)
        }
    }
}
