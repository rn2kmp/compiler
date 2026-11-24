package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.registry.Registry

class IndexGenerator : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> = buildList {
        add(
            GeneratedFile(
                relativePath = "src/index.ts",
                content = """
                import NativeRn2Kmp from "./NativeRn2Kmp";

                export function hello(name: string): string {
                  return NativeRn2Kmp.hello(name);
                }
                
                export { default as NativeRn2KmpView } from "./NativeRn2KmpView";
                """.trimIndent(),
                destination = FileDestination.REACT_NATIVE_PACKAGE
            )
        )
    }
}
