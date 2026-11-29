package dev.rn2kmp.backend.android

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.registry.Registry

class AndroidBackend : Backend<AndroidBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: AndroidBackendConfiguration,
    ): List<GeneratedFile> = buildList {
        addAll(BuildGradleKtsGenerator().generate(registry, configuration))
    }
}
