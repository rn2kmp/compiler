plugins {
    alias(libs.plugins.multiplatform) apply false
    alias(libs.plugins.jvm) apply false
    alias(libs.plugins.maven) apply false
    alias(libs.plugins.kover)
    alias(libs.plugins.dokka)
}

allprojects {
    group = "dev.rn2kmp"
    version = "0.3.0-web-SNAPSHOT"
    project.ext.set("url", "https://github.com/rn2kmp/compiler")
    project.ext.set("license.name", "Apache 2.0")
    project.ext.set("license.url", "https://www.apache.org/licenses/LICENSE-2.0.txt")
    project.ext.set("developer.id", "nathanfallet")
    project.ext.set("developer.name", "Nathan Fallet")
    project.ext.set("developer.email", "contact@nathanfallet.me")
    project.ext.set("developer.url", "https://www.nathanfallet.me")
    project.ext.set("scm.url", "https://github.com/rn2kmp/compiler.git")

    repositories {
        mavenCentral()
    }
}

dependencies {
    dokka(projects.annotations)
    dokka(projects.ir)
    dokka(projects.frontendKsp)
    dokka(projects.backendTypescript)

    kover(projects.annotations)
    kover(projects.ir)
    kover(projects.frontendKsp)
    kover(projects.backendTypescript)
    kover(projects.backendAndroid)
    kover(projects.backendIos)
}
