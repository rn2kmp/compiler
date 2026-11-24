package dev.rn2kmp.ir.backends

import dev.rn2kmp.ir.registry.Registry

interface Backend<C> {
    fun generate(
        registry: Registry,
        configuration: C,
    ): List<GeneratedFile>
}
