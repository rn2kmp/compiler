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
    ): List<GeneratedFile> = index(registry, configuration, web = false)

    internal fun generateWeb(registry: Registry, configuration: TypeScriptBackendConfiguration) =
        index(registry, configuration, web = true)

    private fun index(
        registry: Registry, configuration: TypeScriptBackendConfiguration, web: Boolean,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val types = TypeScriptTypes(bindings)
        val calls = CallWriter(bindings, types)
        val topLevel = bindings.module.methods.filter { it.ownerId() == null }
        val flows = bindings.module.methods.filter { it.target is MethodTarget.ObserveFlow }
        val body = buildString {
            if (flows.isNotEmpty()) {
                appendLine()
                appendLine("let nextFlowSubscription = 0;")
                appendLine("const sameFlowInputs = (a: readonly unknown[], b: readonly unknown[]) =>")
                appendLine("  a.length === b.length && a.every((value, index) => Object.is(value, b[index]));")
                flows.forEach {
                    appendLine()
                    append(flowHook(types, it, it.target as MethodTarget.ObserveFlow))
                }
            }
            topLevel.forEach {
                appendLine()
                append(calls.function(it))
            }
            bindings.components.forEach {
                appendLine()
                append(component(bindings, types, it, web))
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
            if (bindings.components.isNotEmpty() || flows.isNotEmpty()) {
                appendLine("import * as React from 'react';")
            }
            if (bindings.components.isNotEmpty()) {
                if (web) {
                    appendLine("import { mountComponent } from './${configuration.common.moduleName}';")
                    appendLine("import { ComposeHost, type ViewProps } from './ComposeHost';")
                } else {
                    appendLine("import type { ViewProps } from 'react-native';")
                }
            }
            if (topLevel.isNotEmpty() || flows.isNotEmpty()) appendLine("import Native from './${configuration.common.moduleName}';")
            if (!web) bindings.components.forEach {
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
                relativePath = if (web) "web/index.ts" else "src/index.ts",
                content = content,
                destination = FileDestination.REACT_NATIVE_PACKAGE,
            )
        ) + if (web && bindings.components.isNotEmpty()) listOf(WEB_HOST, SKIKO_DECLARATION) else emptyList()
    }

    private fun flowHook(types: TypeScriptTypes, method: ModuleMethod, target: MethodTarget.ObserveFlow) =
        buildString {
            val callable = target.flow.callable
            val owner = target.owner
            val args = callable.parameters.mapIndexed { index, parameter ->
                "arg$index" to parameter.type
            }
            val parameters = callable.parameters.joinToString { "${safeName(it.exportedName)}: ${types.public(it.type)}" }
            val signature = listOfNotNull(
                owner?.let { "instance: ${it.exportedName}" },
                if (args.isEmpty()) null else "...args: [$parameters]",
            )
            val dependencies = listOfNotNull(owner?.let { "handle" }) + args.map { it.first }
            val nativeArguments = listOf("subscriptionId") + listOfNotNull(owner?.let { "handle" }) +
                    args.map { (name, type) -> types.toNative(type, name) }
            val hook = "use" + callable.exportedName.replaceFirstChar { it.uppercaseChar() }
            val payload = types.public(callable.returnType)
            appendLine("export function $hook(${signature.joinToString()}): $payload | undefined {")
            if (owner != null) appendLine("  const handle = instance.handle;")
            if (args.isNotEmpty()) appendLine("  const [${args.joinToString { it.first }}] = args;")
            appendLine("  const inputs: readonly unknown[] = [${dependencies.joinToString()}];")
            appendLine("  const [snapshot, setSnapshot] = React.useState<{inputs: typeof inputs, value?: $payload}>({inputs});")
            appendLine("  const matches = sameFlowInputs(inputs, snapshot.inputs);")
            appendLine("  if (!matches) setSnapshot({inputs});")
            appendLine("  React.useEffect(() => {")
            appendLine("    const subscriptionId = String(++nextFlowSubscription);")
            appendLine("    const currentInputs: readonly unknown[] = [${dependencies.joinToString()}];")
            appendLine("    let active = true;")
            appendLine("    const subscription = Native.${target.emitter.name}(event => {")
            appendLine("      if (active && event.callbackId === subscriptionId) {")
            appendLine("        const value = ${types.fromNative(callable.returnType, "event.value")};")
            appendLine("        setSnapshot(previous => active && sameFlowInputs(previous.inputs, currentInputs)")
            appendLine("          ? {inputs: currentInputs, value}")
            appendLine("          : previous);")
            appendLine("      }")
            appendLine("    });")
            appendLine("    try {")
            appendLine("      Native.${method.name}(${nativeArguments.joinToString()});")
            appendLine("    } catch (error) {")
            appendLine("      active = false;")
            appendLine("      subscription.remove();")
            appendLine("      throw error;")
            appendLine("    }")
            appendLine("    return () => {")
            appendLine("      active = false;")
            appendLine("      subscription.remove();")
            appendLine("      Native.rn2kmpStopFlow(subscriptionId);")
            appendLine("    };")
            appendLine("  }, [${dependencies.joinToString()}]);")
            appendLine("  return matches ? snapshot.value : undefined;")
            appendLine("}")
        }

    private fun component(bindings: Bindings, types: TypeScriptTypes, component: ComponentBinding, web: Boolean) = buildString {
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
        if (web) {
            appendLine("  const { style, testID } = props;")
            appendLine("  return React.createElement(ComposeHost, {")
            appendLine("    name: ${name.quoted()}, mount: mountComponent, style, testID,")
            appendLine("    values: {")
            component.props.forEach { prop ->
                appendLine("      ${prop.name}: ${types.toNative(prop.type, "props.${prop.name}")},")
            }
            appendLine("    },")
            appendLine("    events: {")
            component.events.forEach { event ->
                val args = event.fields.mapIndexed { i, field ->
                    types.fromNative(field.type, "args[$i]")
                }
                appendLine("      ${event.name}: (...args: any[]) => props.${event.name}?.(${args.joinToString()}),")
            }
            appendLine("    },")
            appendLine("  });")
            appendLine("}")
            return@buildString
        }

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
