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
        if (configuration.web) {
            addAll(TurboModuleGenerator().generateWeb(registry, configuration))
            addAll(IndexGenerator().generateWeb(registry, configuration))
            addAll(TypeDeclarationGenerator().generate(registry, configuration.copy(web = true)).map {
                it.copy(relativePath = "web/types.ts")
            })
            addAll(WebKotlinGenerator().generate(registry, configuration.webResources))
        }
        addAll(PackageJsonGenerator().generate(registry, configuration))
    }
}
