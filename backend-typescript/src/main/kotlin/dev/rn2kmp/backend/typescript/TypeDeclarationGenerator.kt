package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.registry.Registry

class TypeDeclarationGenerator : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> = buildList {

    }
}
