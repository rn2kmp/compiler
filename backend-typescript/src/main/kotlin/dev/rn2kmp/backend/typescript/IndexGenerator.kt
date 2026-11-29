package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.*
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/** Generates `src/index.ts`: top-level functions, typed component wrappers and re-exports. */
class IndexGenerator : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val types = TypeScriptTypes(bindings)
        val calls = CallWriter(bindings, types)
        val topLevel = bindings.module.methods.filter { it.ownerId() == null }
        val body = buildString {
            topLevel.forEach {
                appendLine()
                append(calls.function(it))
            }
            bindings.components.forEach {
                appendLine()
                append(component(bindings, types, it))
            }
        }
        val exported = bindings.module.valueTypes.map { it.exportedName } +
                bindings.module.enums.map { it.exportedName } +
                bindings.module.referenceTypes.map { it.exportedName } +
                bindings.module.valueTypes.flatMap {
                    listOf(
                        "toNative${it.exportedName}",
                        "fromNative${it.exportedName}"
                    )
                } +
                listOf("rn2kmpCallback", "rn2kmpNullable", "rn2kmpRecord")
        val used =
            exported.distinct().filter { Regex("(?<![\\w$.])${Regex.escape(it)}(?![\\w$])").containsMatchIn(body) }
        val content = buildString {
            appendLine(GENERATED_HEADER)
            if (bindings.components.isNotEmpty()) {
                appendLine("import * as React from 'react';")
                appendLine("import type { ViewProps } from 'react-native';")
            }
            if (topLevel.isNotEmpty()) appendLine("import Native from './${configuration.common.moduleName}';")
            bindings.components.forEach {
                appendLine("import ${it.specFileName()} from './${it.specFileName()}';")
            }
            if (used.isNotEmpty()) {
                appendLine("import {")
                used.forEach { appendLine("  $it,") }
                appendLine("} from './types';")
            }
            appendLine()
            appendLine("export * from './types';")
            append(body)
        }
        return listOf(
            GeneratedFile(
                relativePath = "src/index.ts",
                content = content,
                destination = FileDestination.REACT_NATIVE_PACKAGE,
            )
        )
    }

    private fun component(bindings: Bindings, types: TypeScriptTypes, component: ComponentBinding) = buildString {
        val name = component.name
        appendLine("export interface ${name}Props extends ViewProps {")
        component.props.forEach { appendLine("  ${it.name}: ${types.public(it.type)};") }
        component.events.forEach { event ->
            val arguments = event.fields.joinToString(", ") { "${it.name}: ${types.public(it.type)}" }
            appendLine("  ${event.name}?: ($arguments) => void;")
        }
        appendLine("}")
        appendLine()
        appendLine("export function $name(props: ${name}Props): React.ReactElement {")
        val names = (component.props.map { it.name } + component.events.map { it.name })
        if (names.isEmpty()) {
            appendLine("  return React.createElement(${component.specFileName()}, props);")
            appendLine("}")
            return@buildString
        }
        appendLine("  const { ${names.joinToString(", ")}, ...rest } = props;")
        appendLine("  return React.createElement(${component.specFileName()}, {")
        appendLine("    ...rest,")
        component.props.forEach { prop ->
            appendLine("    ${prop.name}: ${propToNative(bindings, types, prop.type, prop.name)},")
        }
        component.events.forEach { event ->
            val arguments = event.fields.joinToString(", ") {
                fieldFromNative(bindings, types, it.type, "event.nativeEvent.${it.name}")
            }
            appendLine("    ${event.name}: ${event.name} == null ? undefined : (event: { nativeEvent: any }) => ${event.name}($arguments),")
        }
        appendLine("  });")
        appendLine("}")
    }

    private fun propToNative(bindings: Bindings, types: TypeScriptTypes, type: Type, expression: String): String =
        when (bindings.fabricTransport(type)) {
            FabricTransport.HANDLE -> handle(bindings, type, expression, toNative = true)
            FabricTransport.MIXED -> "${types.toNative(type, expression)} as any"
            else -> expression
        }

    private fun fieldFromNative(bindings: Bindings, types: TypeScriptTypes, type: Type, expression: String): String =
        when (bindings.fabricTransport(type)) {
            FabricTransport.HANDLE -> handle(bindings, type, expression, toNative = false)
            FabricTransport.ENUM -> "$expression as ${types.public(type)}"
            else -> types.fromNative(type, expression)
        }

    /** Fabric handles use an empty string for null. */
    private fun handle(bindings: Bindings, type: Type, expression: String, toNative: Boolean): String {
        val shape = bindings.shape(type)
        val nullable = shape is Shape.Nullable
        val declaration = ((if (shape is Shape.Nullable) shape.inner else shape) as Shape.Reference).declaration
        val singleton = declaration is TypeDeclaration.SingletonType
        return when {
            toNative && singleton -> "''"
            toNative && nullable -> "$expression?.handle ?? null"
            toNative -> "$expression.handle"
            singleton && nullable -> "$expression === '' ? null : ${declaration.exportedName}"
            singleton -> declaration.exportedName
            nullable -> "$expression === '' ? null : new ${declaration.exportedName}($expression)"
            else -> "new ${declaration.exportedName}($expression)"
        }
    }
}
