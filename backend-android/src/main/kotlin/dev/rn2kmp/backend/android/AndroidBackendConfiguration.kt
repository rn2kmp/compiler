package dev.rn2kmp.backend.android

import dev.rn2kmp.ir.backends.BackendConfiguration

data class AndroidBackendConfiguration(
    val common: BackendConfiguration,
    val androidNamespace: String,
)
