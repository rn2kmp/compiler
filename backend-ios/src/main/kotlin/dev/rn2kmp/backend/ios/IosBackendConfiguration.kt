package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.backends.BackendConfiguration

data class IosBackendConfiguration(
    val common: BackendConfiguration,
    /** Base name of the Kotlin/Native framework, also the prefix of its Objective-C names. */
    val frameworkName: String,
    /** Name of the CocoaPods spec of the KMP project (e.g. `shared`). */
    val podName: String,
    /** Minimum iOS version of the generated pod. */
    val iosDeploymentTarget: String = "15.1",
)
