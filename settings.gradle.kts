rootProject.name = "compiler"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

include(":annotations")
include(":ir")
include(":frontend-ksp")
include(":backend-typescript")
include(":backend-android")
include(":backend-ios")
