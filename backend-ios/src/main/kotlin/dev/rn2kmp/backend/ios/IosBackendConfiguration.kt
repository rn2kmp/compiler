package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.backends.BackendConfiguration

data class IosBackendConfiguration(
    val common: BackendConfiguration,
    /** Base name of the Kotlin/Native framework, the module its header is imported from. */
    val frameworkName: String,
    /** Name of the CocoaPods spec of the KMP project (e.g. `shared`). */
    val podName: String,
    /** Minimum iOS version of the generated pod. */
    val iosDeploymentTarget: String = "15.1",
) {
    /** Prefix of the Objective-C names in the framework header, derived from [frameworkName] as Kotlin/Native does. */
    val objcPrefix: String
        get() = objcPrefix(frameworkName)
}

/**
 * Kotlin/Native abbreviation of a framework name: capitalized, without symbols, then reduced to its capitals when
 * it has at least three (`shared` gives `Shared`, `MyKit` gives `MyKit`, `ReactNativeKmp` gives `RNK`).
 */
internal fun objcPrefix(frameworkName: String): String {
    val normalized = frameworkName.replaceFirstChar { it.uppercaseChar() }
        .filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }
    val capitals = normalized.filterIndexed { index, char -> index == 0 || char.isUpperCase() }
    return if (capitals.length >= 3) capitals else normalized
}
