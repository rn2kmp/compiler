package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.registry.Registry

class TypeScriptBackend : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> = buildList {
        addAll(TurboModuleGenerator().generate(registry, configuration))
        addAll(ComponentGenerator().generate(registry, configuration))
        addAll(TypeDeclarationGenerator().generate(registry, configuration))
        addAll(IndexGenerator().generate(registry, configuration))
        addAll(PackageJsonGenerator().generate(registry, configuration))
    }
}
