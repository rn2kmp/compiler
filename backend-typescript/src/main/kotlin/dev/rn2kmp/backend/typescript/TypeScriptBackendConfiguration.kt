package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.BackendConfiguration

data class TypeScriptBackendConfiguration(
    val common: BackendConfiguration,
    val web: Boolean = false,
    val webResources: Boolean = false,
)
