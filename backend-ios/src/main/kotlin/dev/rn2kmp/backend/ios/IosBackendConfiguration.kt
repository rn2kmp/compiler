package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.backends.BackendConfiguration

data class IosBackendConfiguration(
    val common: BackendConfiguration,
    val frameworkName: String,
)
