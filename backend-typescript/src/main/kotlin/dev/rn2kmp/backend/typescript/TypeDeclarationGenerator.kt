package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.Bindings
import dev.rn2kmp.ir.bindings.BridgeParameter
import dev.rn2kmp.ir.bindings.MethodTarget
import dev.rn2kmp.ir.bindings.ModuleMethod
import dev.rn2kmp.ir.callables.CallableOwner
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/**
 * Generates `src/types.ts`: the public value types, enums, reference classes and singletons,
 * the converters between their public and spec forms, and the callback registry.
 */
class TypeDeclarationGenerator : Backend<TypeScriptBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: TypeScriptBackendConfiguration,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val types = TypeScriptTypes(bindings)
        val calls = CallWriter(bindings, types)
        val module = bindings.module
        val methodsByOwner = module.methods.groupBy { it.ownerId() }
        val companionOuters = registry.types.filterIsInstance<TypeDeclaration.ReferenceType>()
            .mapNotNull { outer -> outer.companionId?.let { it to outer } }.toMap()

        val content = buildString {
            appendLine(GENERATED_HEADER)
            appendLine("import Native from './${configuration.common.moduleName}';")
            appendLine("import type * as Spec from './${configuration.common.moduleName}';")
            appendLine()
            appendLine(RUNTIME)

            module.enums.forEach { enum ->
                appendLine()
                val entries = enum.entries.joinToString(" | ") { it.exportedName.quoted() }.ifEmpty { "never" }
                appendLine("export type ${enum.exportedName} = $entries;")
                appendLine("export const ${enum.exportedName} = {")
                enum.entries.forEach { appendLine("  ${it.exportedName}: ${it.exportedName.quoted()} as const,") }
                methodsByOwner[enum.identity.id].orEmpty()
                    .forEach { append(calls.member(it, static = false, objectLiteral = true)) }
                appendLine("};")
            }

            module.valueTypes.forEach { value ->
                appendLine()
                appendLine("export interface ${value.exportedName} {")
                value.fields.forEach { appendLine("  ${it.exportedName}: ${types.public(it.type)};") }
                appendLine("}")
                val methods = methodsByOwner[value.identity.id].orEmpty()
                if (methods.isNotEmpty()) {
                    appendLine("export const ${value.exportedName} = {")
                    methods.forEach { append(calls.member(it, static = false, objectLiteral = true)) }
                    appendLine("};")
                }
                val type = Type.Declared(value.identity.id)
                if (types.needsConversion(type)) {
                    val name = value.exportedName
                    appendLine("export function toNative$name(value: $name): Spec.$name {")
                    appendLine("  return {")
                    value.fields.forEach {
                        appendLine("    ${it.exportedName}: ${types.toNative(it.type, "value.${it.exportedName}")},")
                    }
                    appendLine("  };")
                    appendLine("}")
                    appendLine("export function fromNative$name(value: Spec.$name): $name {")
                    appendLine("  return {")
                    value.fields.forEach {
                        appendLine("    ${it.exportedName}: ${types.fromNative(it.type, "value.${it.exportedName}")},")
                    }
                    appendLine("  };")
                    appendLine("}")
                }
            }

            parentsFirst(module.referenceTypes).forEach { declaration ->
                // Companion members are static members of their outer class.
                if (declaration.identity.id in companionOuters) return@forEach
                appendLine()
                when (declaration) {
                    is TypeDeclaration.SingletonType -> {
                        appendLine("export const ${declaration.exportedName} = {")
                        methodsByOwner[declaration.identity.id].orEmpty()
                            .forEach { append(calls.member(it, static = false, objectLiteral = true)) }
                        appendLine("};")
                    }

                    else -> {
                        val parent = (declaration as? TypeDeclaration.ReferenceType)?.superTypes
                            ?.filterIsInstance<Type.Declared>()
                            ?.firstOrNull { superType -> module.referenceTypes.any { it.identity.id == superType.declarationId && it !is TypeDeclaration.SingletonType } }
                            ?.let { bindings.declaration(it.declarationId).exportedName }
                        val extends = parent?.let { " extends $it" }.orEmpty()
                        appendLine("export class ${declaration.exportedName}$extends {")
                        if (parent == null) {
                            appendLine("  /** Handle of the Kotlin object. Instances are created by the native side. */")
                            appendLine("  readonly handle: string;")
                            appendLine()
                            appendLine("  constructor(handle: string) {")
                            appendLine("    this.handle = handle;")
                            appendLine("  }")
                            appendLine()
                            appendLine("  /** Releases the Kotlin object. The instance must not be used afterwards. */")
                            appendLine("  release(): void {")
                            appendLine("    Native.releaseHandle(this.handle);")
                            appendLine("  }")
                        }
                        methodsByOwner[declaration.identity.id].orEmpty().forEach {
                            append(
                                calls.member(
                                    it,
                                    static = it.target is MethodTarget.Construct,
                                    objectLiteral = false
                                )
                            )
                        }
                        if (declaration is TypeDeclaration.ReferenceType) {
                            declaration.companionId?.let { methodsByOwner[it] }.orEmpty().forEach {
                                append(calls.member(it, static = true, objectLiteral = false))
                            }
                        }
                        appendLine("}")
                    }
                }
            }

            if (module.emitters.isNotEmpty()) appendLine()
            module.emitters.forEach { emitter ->
                val arguments = listOf("event.callbackId") +
                        emitter.fields.map { types.fromNative(it.type, "event.${it.name}") }
                appendLine("Native.${emitter.name}((event) => rn2kmpInvoke(${arguments.joinToString(", ")}));")
            }
        }
        return listOf(
            GeneratedFile(
                relativePath = "src/types.ts",
                content = content,
                destination = FileDestination.REACT_NATIVE_PACKAGE,
            )
        )
    }

    /** Orders classes so a parent is declared before its subclasses, as classes are not hoisted. */
    private fun parentsFirst(declarations: List<TypeDeclaration>): List<TypeDeclaration> {
        val byId = declarations.associateBy { it.identity.id }
        val ordered = linkedMapOf<String, TypeDeclaration>()
        fun visit(declaration: TypeDeclaration, path: Set<String>) {
            if (declaration.identity.id in ordered || declaration.identity.id in path) return
            (declaration as? TypeDeclaration.ReferenceType)?.superTypes?.filterIsInstance<Type.Declared>()
                ?.mapNotNull { byId[it.declarationId] }
                ?.forEach { visit(it, path + declaration.identity.id) }
            ordered[declaration.identity.id] = declaration
        }
        declarations.forEach { visit(it, emptySet()) }
        return ordered.values.toList()
    }

    private companion object {
        val RUNTIME = """
            export function rn2kmpNullable<T, R>(value: T | null | undefined, map: (value: T) => R): R | null {
              return value == null ? null : map(value);
            }

            export function rn2kmpRecord<T, R>(
              value: { [key: string]: T },
              map: (value: T) => R,
            ): { [key: string]: R } {
              const result: { [key: string]: R } = {};
              for (const key of Object.keys(value)) {
                result[key] = map(value[key]);
              }
              return result;
            }

            // Kotlin can call a lambda at any time, so registered callbacks are kept for the app lifetime.
            const rn2kmpCallbacks = new Map<string, (...args: any[]) => void>();
            let rn2kmpNextCallbackId = 0;

            export function rn2kmpCallback(callback: (...args: any[]) => void): string {
              const callbackId = String(rn2kmpNextCallbackId++);
              rn2kmpCallbacks.set(callbackId, callback);
              return callbackId;
            }

            function rn2kmpInvoke(callbackId: string, ...args: any[]): void {
              rn2kmpCallbacks.get(callbackId)?.(...args);
            }
        """.trimIndent()
    }
}

/** Id of the declaration a module method belongs to, `null` for top-level members. */
internal fun ModuleMethod.ownerId(): String? = when (val target = target) {
    is MethodTarget.Call -> target.callable.owner.typeId()
    is MethodTarget.Construct -> target.type.identity.id
    is MethodTarget.Get -> target.property.owner.typeId()
    is MethodTarget.Set -> target.property.owner.typeId()
    MethodTarget.Release, MethodTarget.StopFlow, is MethodTarget.ObserveFlow -> "internal"
}

private fun CallableOwner.typeId(): String? = when (this) {
    CallableOwner.TopLevel -> null
    is CallableOwner.Object -> typeId
    is CallableOwner.Companion -> typeId
    is CallableOwner.Instance -> typeId
}

/** Writes the public wrappers calling the TurboModule. */
internal class CallWriter(private val bindings: Bindings, private val types: TypeScriptTypes) {
    /** A top-level exported function. */
    fun function(method: ModuleMethod): String = buildString {
        val (name, parameters) = publicSignature(method)
        val prefix = when (method.target) {
            is MethodTarget.Get, is MethodTarget.Set -> method.name
            else -> name
        }
        appendLine("export function $prefix(${parameters.joinToString(", ")}): ${returnType(method)} {")
        append(body(method, "  "))
        appendLine("}")
    }

    /**
     * A member of a class ([objectLiteral] false) or of an object literal. Properties become
     * accessors on classes and object literals, constructors become static factories.
     */
    fun member(method: ModuleMethod, static: Boolean, objectLiteral: Boolean): String = buildString {
        val indent = "  "
        val modifier = if (static && !objectLiteral) "static " else ""
        val separator = if (objectLiteral) "," else ""
        val (name, parameters) = publicSignature(method)
        val instanceMember = method.parameters.firstOrNull() is BridgeParameter.Instance && !objectLiteral
        // Accessors cannot take parameters: extension properties and explicit instances stay methods.
        val accessor = method.parameters.none { it is BridgeParameter.Receiver } &&
                (method.parameters.none { it is BridgeParameter.Instance } || instanceMember)
        when (val target = method.target) {
            is MethodTarget.Get -> if (accessor) {
                appendLine()
                appendLine("$indent${modifier}get ${target.property.exportedName}(): ${returnType(method)} {")
                append(body(method, indent.repeat(2), instance = "this"))
                appendLine("$indent}$separator")
                return@buildString
            }

            is MethodTarget.Set -> if (accessor) {
                appendLine()
                val value = method.parameters.last() as BridgeParameter.Value
                appendLine("$indent${modifier}set ${target.property.exportedName}(value: ${types.public(value.type)}) {")
                append(body(method, indent.repeat(2), instance = "this"))
                appendLine("$indent}$separator")
                return@buildString
            }

            else -> Unit
        }
        val memberName = when (val target = method.target) {
            is MethodTarget.Construct -> target.constructor.exportedName
                ?: if (name.endsWith("_new")) "create" else name.substringAfterLast('_')

            is MethodTarget.Get, is MethodTarget.Set -> method.name.substringAfter('_')
            else -> name
        }
        val publicParameters = if (instanceMember) parameters.drop(1) else parameters
        appendLine()
        appendLine("$indent$modifier$memberName(${publicParameters.joinToString(", ")}): ${returnType(method)} {")
        append(body(method, indent.repeat(2), instance = if (instanceMember) "this" else null))
        appendLine("$indent}$separator")
    }

    private fun publicSignature(method: ModuleMethod): Pair<String, List<String>> {
        val name = when (val target = method.target) {
            is MethodTarget.Call -> target.callable.exportedName
            is MethodTarget.Construct -> method.name
            else -> method.name
        }
        return name to method.parameters.map { "${it.name}: ${publicType(it)}" }
    }

    private fun publicType(parameter: BridgeParameter): String = when (parameter) {
        is BridgeParameter.Instance -> types.public(Type.Declared(parameter.declaration.identity.id))
        is BridgeParameter.Receiver -> types.public(parameter.type)
        is BridgeParameter.Value -> types.public(parameter.type)
        is BridgeParameter.Callback -> {
            val arguments = parameter.emitter.fields.joinToString(", ") { "${it.name}: ${types.public(it.type)}" }
            "(($arguments) => void)" + if (parameter.isNullable) " | null" else ""
        }

        is BridgeParameter.Handle -> "string"
    }

    fun returnType(method: ModuleMethod): String {
        val type = if (method.returnType.isVoid()) "void" else types.public(method.returnType)
        return if (method.isAsync) "Promise<$type>" else type
    }

    private fun argument(parameter: BridgeParameter, instance: String?): String = when (parameter) {
        is BridgeParameter.Instance ->
            types.toNative(Type.Declared(parameter.declaration.identity.id), instance ?: parameter.name)

        is BridgeParameter.Receiver -> types.toNative(parameter.type, parameter.name)
        is BridgeParameter.Value -> types.toNative(parameter.type, parameter.name)
        is BridgeParameter.Callback -> if (parameter.isNullable) {
            "rn2kmpNullable(${parameter.name}, rn2kmpCallback)"
        } else {
            "rn2kmpCallback(${parameter.name})"
        }

        is BridgeParameter.Handle -> parameter.name
    }

    private fun body(method: ModuleMethod, indent: String, instance: String? = null): String = buildString {
        val arguments = method.parameters.joinToString(", ") {
            argument(it, if (it is BridgeParameter.Instance) instance else null)
        }
        val call = "Native.${method.name}($arguments)"
        when {
            method.isAsync && method.returnType.isVoid() -> appendLine("${indent}return $call.then(() => undefined);")
            method.isAsync && types.needsConversion(method.returnType) ->
                appendLine("${indent}return $call.then((value) => ${types.fromNative(method.returnType, "value")});")

            method.isAsync -> appendLine("${indent}return $call;")
            method.returnType.isVoid() -> appendLine("$indent$call;")
            else -> appendLine("${indent}return ${types.fromNative(method.returnType, call)};")
        }
    }
}
