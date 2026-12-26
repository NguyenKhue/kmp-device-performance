plugins {
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
}

allprojects {
    group = "dev.lowtide.deviceperf"
    version = "0.1.0-alpha03"
}

// GitHub Packages of this repository. CI publishes with its own GITHUB_TOKEN; a person publishing
// by hand puts gpr.user / gpr.key in ~/.gradle/gradle.properties. Never in this repo.
subprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(project.name)
                    description.set("Device tiering (Low / Mid / High) for Kotlin Multiplatform")
                    url.set("https://github.com/NguyenKhue/kmp-device-performance")
                    licenses {
                        license {
                            name.set("The Apache License, Version 2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        }
                    }
                    scm {
                        url.set("https://github.com/NguyenKhue/kmp-device-performance")
                    }
                }
            }
            repositories {
                maven("https://maven.pkg.github.com/NguyenKhue/kmp-device-performance") {
                    name = "GitHubPackages"
                    credentials {
                        username = providers.environmentVariable("GITHUB_ACTOR")
                            .orElse(providers.gradleProperty("gpr.user")).orNull
                        password = providers.environmentVariable("GITHUB_TOKEN")
                            .orElse(providers.gradleProperty("gpr.key")).orNull
                    }
                }
            }
        }
    }
}
