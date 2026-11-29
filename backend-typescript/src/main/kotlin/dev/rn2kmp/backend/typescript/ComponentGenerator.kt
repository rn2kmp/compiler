package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.*
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.Type

/**
 * Generates one Fabric codegen spec per component.
 *
 * File names end with `NativeComponent.ts` so the React Native Babel plugin generates their
 * static view configs.
 */
class ComponentGenerator : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        return bindings.components.map { component ->
            GeneratedFile(
                relativePath = "src/${component.specFileName()}.ts",
                content = spec(bindings, component),
                destination = FileDestination.REACT_NATIVE_PACKAGE,
            )
        }
    }

    private fun spec(bindings: Bindings, component: ComponentBinding) = buildString {
        appendLine(GENERATED_HEADER)
        appendLine("import type { CodegenTypes, HostComponent, ViewProps } from 'react-native';")
        appendLine("import { codegenNativeComponent } from 'react-native';")
        appendLine()
        appendLine("export interface NativeProps extends ViewProps {")
        component.props.forEach { prop ->
            appendLine("  ${propDeclaration(bindings, prop.name, prop.type)};")
        }
        component.events.forEach { event ->
            val payload = if (event.fields.isEmpty()) "null" else event.fields.joinToString(
                separator = "; ",
                prefix = "Readonly<{ ",
                postfix = " }>",
            ) { "${it.name}: ${eventFieldType(bindings.fabricTransport(it.type))}" }
            appendLine("  ${event.name}?: CodegenTypes.DirectEventHandler<$payload>;")
        }
        appendLine("}")
        appendLine()
        appendLine(
            "export default codegenNativeComponent<NativeProps>(${component.name.quoted()}) as HostComponent<NativeProps>;"
        )
    }

    private fun propDeclaration(bindings: Bindings, name: String, type: Type): String =
        when (bindings.fabricTransport(type)) {
            FabricTransport.BOOLEAN -> "$name: boolean"
            FabricTransport.INT32 -> "$name: CodegenTypes.Int32"
            FabricTransport.FLOAT -> "$name: CodegenTypes.Float"
            FabricTransport.DOUBLE -> "$name: CodegenTypes.Double"
            FabricTransport.STRING -> "$name: string"
            FabricTransport.ENUM -> {
                val enum = (bindings.shape(type) as Shape.Enum).declaration
                val entries = enum.entries.joinToString(" | ") { it.exportedName.quoted() }
                "$name?: CodegenTypes.WithDefault<$entries, ${enum.entries.first().exportedName.quoted()}>"
            }

            FabricTransport.HANDLE -> "$name?: CodegenTypes.WithDefault<string, null>"
            FabricTransport.MIXED -> "$name?: CodegenTypes.UnsafeMixed"
        }

    private fun eventFieldType(transport: FabricTransport) = when (transport) {
        FabricTransport.BOOLEAN -> "boolean"
        FabricTransport.INT32 -> "CodegenTypes.Int32"
        FabricTransport.FLOAT -> "CodegenTypes.Float"
        FabricTransport.DOUBLE -> "CodegenTypes.Double"
        FabricTransport.STRING, FabricTransport.ENUM, FabricTransport.HANDLE -> "string"
        FabricTransport.MIXED -> "CodegenTypes.UnsafeMixed"
    }
}

internal fun ComponentBinding.specFileName() = "${name}NativeComponent"
