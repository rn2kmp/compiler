package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.Bindings
import dev.rn2kmp.ir.bindings.BridgeParameter
import dev.rn2kmp.ir.bindings.ModuleMethod
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.Type

/**
 * Generates the TurboModule codegen spec.
 *
 * Codegen requires every type to be declared in the spec file itself, so value types, enums
 * and callback payloads are declared here, and the public API imports them as types only.
 */
class TurboModuleGenerator : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> = spec(registry, configuration, web = false)

    internal fun generateWeb(registry: Registry, configuration: TypeScriptBackendConfiguration) =
        spec(registry, configuration, web = true)

    private fun spec(
        registry: Registry, configuration: TypeScriptBackendConfiguration, web: Boolean,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val types = TypeScriptTypes(bindings)
        val module = bindings.module
        val content = buildString {
            appendLine(GENERATED_HEADER)
            if (web) {
                appendLine("import * as Kotlin from './kotlin/bridge.mjs';")
                appendLine("type Emitter<T> = (listener: (event: T) => void) => { remove(): void };")
            } else {
                appendLine("import type { CodegenTypes, TurboModule } from 'react-native';")
                appendLine("import { TurboModuleRegistry } from 'react-native';")
            }
            module.enums.forEach { enum ->
                appendLine()
                val entries = enum.entries.joinToString(" | ") { it.exportedName.quoted() }.ifEmpty { "never" }
                appendLine("export type ${enum.exportedName} = $entries;")
            }
            module.valueTypes.forEach { value ->
                appendLine()
                appendLine("export type ${value.exportedName} = {")
                value.fields.forEach { appendLine("  ${it.exportedName}: ${types.spec(it.type)};") }
                appendLine("};")
            }
            module.emitters.forEach { emitter ->
                appendLine()
                appendLine("export type ${emitter.payloadName()} = {")
                appendLine("  callbackId: string;")
                emitter.fields.forEach { appendLine("  ${it.name}: ${types.spec(it.type)};") }
                appendLine("};")
            }
            appendLine()
            appendLine(if (web) "export interface Spec {" else "export interface Spec extends TurboModule {")
            module.methods.forEach { appendLine("  ${signature(it, types)};") }
            module.emitters.forEach {
                val emitter = if (web) "Emitter" else "CodegenTypes.EventEmitter"
                appendLine("  readonly ${it.name}: $emitter<${it.payloadName()}>;")
            }
            appendLine("}")
            appendLine()
            if (web) {
                appendLine("const listeners = new Map<string, Set<(event: any) => void>>();")
                appendLine("Kotlin.rn2kmpSetEmitter((name: string, event: unknown) => {")
                appendLine("  listeners.get(name)?.forEach(listener => listener(event));")
                appendLine("});")
                appendLine("const transport: Spec = {")
                module.methods.forEach { method ->
                    val args = method.parameters.joinToString { it.name }
                    appendLine("  ${method.name}: ($args) => Kotlin.rn2kmpCall(${method.name.quoted()}, [$args]),")
                }
                module.emitters.forEach { emitter ->
                    appendLine("  ${emitter.name}: listener => {")
                    appendLine("    const current = listeners.get(${emitter.name.quoted()}) ?? new Set();")
                    appendLine("    listeners.set(${emitter.name.quoted()}, current);")
                    appendLine("    current.add(listener);")
                    appendLine("    return { remove: () => { current.delete(listener); } };")
                    appendLine("  },")
                }
                appendLine("};")
                appendLine("export const mountComponent = Kotlin.rn2kmpMount;")
                appendLine("export default transport;")
            } else {
                appendLine("export default TurboModuleRegistry.getEnforcing<Spec>(${configuration.common.moduleName.quoted()});")
            }
        }
        return listOf(
            GeneratedFile(
                relativePath = "${if (web) "web" else "src"}/${configuration.common.moduleName}.ts",
                content = content,
                destination = FileDestination.REACT_NATIVE_PACKAGE,
            )
        )
    }

    private fun signature(method: ModuleMethod, types: TypeScriptTypes): String {
        val parameters = method.parameters.joinToString(", ") { "${it.name}: ${specType(it, types)}" }
        return "${method.name}($parameters): ${specReturnType(method, types)}"
    }

    companion object {
        internal fun specType(parameter: BridgeParameter, types: TypeScriptTypes): String = when (parameter) {
            is BridgeParameter.Instance -> types.spec(Type.Declared(parameter.declaration.identity.id))
            is BridgeParameter.Receiver -> types.spec(parameter.type)
            is BridgeParameter.Value -> types.spec(parameter.type)
            is BridgeParameter.Callback -> if (parameter.isNullable) "string | null" else "string"
            is BridgeParameter.Handle -> "string"
        }

        /**
         * Codegen makes `void` methods asynchronous, which would reorder them with synchronous calls
         * (a setter followed by a getter). Unit functions therefore return a placeholder boolean.
         */
        internal fun specReturnType(method: ModuleMethod, types: TypeScriptTypes): String = when {
            method.isAsync -> "Promise<${if (method.returnType.isVoid()) "void" else types.spec(method.returnType)}>"
            method.returnType.isVoid() -> "boolean"
            else -> types.spec(method.returnType)
        }
    }
}

internal fun Type.isVoid() = this == Type.Unit || this == Type.Nothing

internal fun dev.rn2kmp.ir.bindings.CallbackEmitter.payloadName() = name.capitalized() + "Event"
