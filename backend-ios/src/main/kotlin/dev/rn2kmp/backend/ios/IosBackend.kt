package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.registry.Registry

class IosBackend : Backend<IosBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: IosBackendConfiguration,
    ): List<GeneratedFile> = buildList {
        addAll(PodspecGenerator().generate(registry, configuration))
    }
}
