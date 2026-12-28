package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.Bindings
import dev.rn2kmp.ir.registry.Registry

/** Lets Node inspect routes from a native-only package without loading React Native codegen. */
internal class NativeServerGenerator : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val moduleName = configuration.common.moduleName
        val transport = buildString {
            appendLine(GENERATED_HEADER)
            appendLine("import type { Spec } from '../src/$moduleName';")
            appendLine("export type * from '../src/$moduleName';")
            appendLine()
            appendLine("function unavailable(): never {")
            appendLine("  throw new Error('This RN2KMP function requires a native runtime. Add a Kotlin/JS browser target to use it on the web.');")
            appendLine("}")
            appendLine()
            appendLine("const transport: Spec = {")
            bindings.module.methods.forEach { appendLine("  ${it.name}: unavailable,") }
            bindings.module.emitters.forEach { appendLine("  ${it.name}: () => ({ remove() {} }),") }
            appendLine("};")
            appendLine("export default transport;")
        }
        val components = bindings.components.map { component ->
            val specName = component.specFileName()
            serverFile(
                "$specName.ts",
                """
                    $GENERATED_HEADER
                    import type { NativeProps } from '../src/$specName';

                    export default function Placeholder(_props: NativeProps) {
                      return null;
                    }
                """.trimIndent() + "\n",
            )
        }
        return listOf(serverFile("$moduleName.ts", transport)) + components
    }

    private fun serverFile(name: String, source: String): GeneratedFile =
        GeneratedFile("server/$name", source, FileDestination.REACT_NATIVE_PACKAGE)
}
