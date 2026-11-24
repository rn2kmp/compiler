package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.registry.Registry

class TurboModuleGenerator : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> = buildList {
        add(
            GeneratedFile(
                relativePath = "src/NativeRn2Kmp.ts",
                content = """
                import type { TurboModule } from "react-native";
                import { TurboModuleRegistry } from "react-native";

                export interface Spec extends TurboModule {
                  hello(name: string): string; // TODO: Generate here
                }

                export default TurboModuleRegistry.getEnforcing<Spec>("NativeRn2Kmp");
                """.trimIndent(),
                destination = FileDestination.REACT_NATIVE_PACKAGE
            )
        )
    }
}
