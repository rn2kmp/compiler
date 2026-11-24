package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.registry.Registry

class ComponentGenerator : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> = buildList {
        add(
            GeneratedFile(
                relativePath = "src/NativeRn2KmpView.ts",
                content = """
                import type { ViewProps } from "react-native";
                import { codegenNativeComponent } from "react-native";
                
                export interface NativeProps extends ViewProps {
                  text: string;
                }
                
                export default codegenNativeComponent<NativeProps>("NativeRn2KmpView");
                """.trimIndent(),
                destination = FileDestination.REACT_NATIVE_PACKAGE
            )
        )
    }
}
