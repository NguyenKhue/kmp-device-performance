plugins {
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
}

allprojects {
    group = "dev.lowtide.deviceperf"
    version = "0.1.0"
}

// GitHub Packages, private to lowtide-club. CI publishes with its own GITHUB_TOKEN; a person
// publishing by hand puts gpr.user / gpr.key in ~/.gradle/gradle.properties. Never in this repo.
subprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            repositories {
                maven("https://maven.pkg.github.com/lowtide-club/kmp-device-performance") {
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
