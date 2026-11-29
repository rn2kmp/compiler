package dev.rn2kmp.backend.android

import dev.rn2kmp.ir.backends.BackendConfiguration

data class AndroidBackendConfiguration(
    val common: BackendConfiguration,
    /** Maven coordinates (`group:artifact:version`) of the KMP Android artifact. */
    val kmpArtifact: String,
    /** Path from the package root to the KMP Gradle root (where `gradlew` lives). */
    val kmpRootDirectory: String,
    /** Gradle path of the KMP project (e.g. `:shared`). */
    val kmpProjectPath: String,
    /** Path from the package root to the local Maven repository the KMP project publishes to. */
    val mavenRepositoryDirectory: String,
    /** Gradle tasks of the KMP project that fill [mavenRepositoryDirectory]. */
    val publishTasks: List<String>,
)
