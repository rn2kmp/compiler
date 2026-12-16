package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.Runtime
import dev.rn2kmp.ir.registry.Registry

class IosBackend : Backend<IosBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: IosBackendConfiguration,
    ): List<GeneratedFile> = buildList {
        addAll(PodspecGenerator().generate(registry, configuration))
        addAll(ModuleGenerator().generate(registry, configuration))
        addAll(ComponentGenerator().generate(registry, configuration))
        add(Runtime.file(FileDestination.KMP_IOS_MAIN, includeFlows = registry.flows.isNotEmpty()))
    }
}
