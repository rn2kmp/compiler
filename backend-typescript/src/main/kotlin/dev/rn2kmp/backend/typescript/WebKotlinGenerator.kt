package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.*
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.Type
import kotlinx.serialization.json.JsonPrimitive

internal class WebKotlinGenerator {
    fun generate(registry: Registry): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val conversions = WireConversions(bindings)
        val invocation = KotlinInvocation(bindings, conversions, { name, _ -> name }) { name, payload ->
            "rn2kmpEmit(${literal(name)}, rn2kmpWireToJs($payload))"
        }
        val dispatch = buildString {
            appendLine("@JsExport")
            appendLine("fun rn2kmpCall(method: String, args: dynamic): dynamic = when (method) {")
            for (method in bindings.module.methods) {
                appendLine("    ${literal(method.name)} -> {")
                method.parameters.forEachIndexed { index, parameter ->
                    val isHandle = when (parameter) {
                        is BridgeParameter.Handle, is BridgeParameter.Callback -> true
                        is BridgeParameter.Instance ->
                            bindings.shape(Type.Declared(parameter.declaration.identity.id)) is Shape.Reference
                        else -> false
                    }
                    val cast = if (isHandle) " as String?" else ""
                    appendLine("        val ${conversions.kotlin.name(parameter.name)} = rn2kmpJsToWire(args[$index])$cast")
                }
                val call = invocation.call(method)
                if (method.isAsync) {
                    val body = if (method.returnType.isVoid()) "$call; null" else conversions.toJs(method.returnType, call)
                    appendLine("        rn2kmpPromise { $body }")
                } else if (method.returnType.isVoid()) {
                    appendLine("        $call")
                    appendLine("        true")
                } else {
                    appendLine("        rn2kmpWireToJs(${conversions.toJs(method.returnType, call)})")
                }
                appendLine("    }")
            }
            appendLine("    else -> error(\"Unknown RN2KMP method: \$method\")")
            appendLine("}")
        }
        val content = buildString {
            appendLine(GENERATED_HEADER)
            appendLine("@file:OptIn(kotlin.js.ExperimentalJsExport::class, kotlin.ExperimentalUnsignedTypes::class)")
            appendLine("package ${Runtime.PACKAGE}")
            appendLine()
            if (bindings.components.isNotEmpty()) {
                appendLine("import androidx.compose.runtime.mutableStateOf")
                appendLine("import androidx.compose.ui.ExperimentalComposeUiApi")
                appendLine("import androidx.compose.ui.window.ComposeViewport")
                appendLine("import org.w3c.dom.Element")
            }
            appendLine("import kotlin.js.Promise")
            appendLine("import kotlin.coroutines.Continuation")
            appendLine("import kotlin.coroutines.EmptyCoroutineContext")
            appendLine("import kotlin.coroutines.startCoroutine")
            invocation.imports.forEach { appendLine("import $it") }
            appendLine()
            if (registry.flows.isNotEmpty()) appendLine("private val flowSubscriptions = Rn2KmpFlowSubscriptions()")
            appendLine(RUNTIME)
            appendLine(dispatch)
            appendLine(mount(bindings, conversions))
        }
        return listOf(
            GeneratedFile("dev/rn2kmp/generated/Rn2KmpWeb.kt", content, FileDestination.KMP_JS_MAIN),
            Runtime.file(FileDestination.KMP_JS_MAIN, includeFlows = registry.flows.isNotEmpty()),
            GeneratedFile("web/kotlin/bridge.d.mts", DECLARATIONS, FileDestination.REACT_NATIVE_PACKAGE),
        )
    }

    private fun mount(bindings: Bindings, conversions: WireConversions) = buildString {
        val kotlin = conversions.kotlin
        if (bindings.components.isNotEmpty()) appendLine("@OptIn(ExperimentalComposeUiApi::class)")
        appendLine("@JsExport")
        appendLine("fun rn2kmpMount(name: String, element: dynamic, props: dynamic, events: dynamic): dynamic = when (name) {")
        for (component in bindings.components) {
            appendLine("    ${literal(component.name)} -> {")
            // Wrap the incoming JS object in one snapshot so a React update changes every prop together.
            appendLine("        val state = mutableStateOf<Any?>(props)")
            appendLine("        val viewport = element.unsafeCast<Element>()")
            appendLine("        ComposeViewport(viewportContainer = viewport) {")
            val callable = component.callable
            val function = kotlin.staticOwner(callable)?.let { "$it.${kotlin.name(callable.identity.kotlinName)}" }
                ?: kotlin.qualified(callable.identity.qualifiedName)
            appendLine("            $function(")
            for (prop in component.props) {
                val value = "rn2kmpJsToWire(state.value.asDynamic()[${literal(prop.name)}])"
                appendLine("                ${kotlin.name(prop.kotlinName)} = ${conversions.fromJs(prop.type, value)},")
            }
            for (event in component.events) {
                val params = event.fields.indices.map { "p$it" }
                val args = event.fields.mapIndexed { index, field ->
                    "rn2kmpWireToJs(${conversions.toJs(field.type, params[index])})"
                }
                val arrow = if (params.isEmpty()) "" else "${params.joinToString()} -> "
                appendLine("                ${kotlin.name(event.kotlinName)} = { $arrow" +
                    "events[${literal(event.name)}](${args.joinToString()}); Unit },")
            }
            appendLine("            )")
            appendLine("        }")
            appendLine("        val update: (dynamic) -> Unit = { state.value = it }")
            appendLine("        update")
            appendLine("    }")
        }
        appendLine("    else -> error(\"Unknown RN2KMP component: \$name\")")
        appendLine("}")
    }

    private fun literal(value: String) = JsonPrimitive(value).toString().replace("$", "\\$")

    private companion object {
        val DECLARATIONS = """
            export function rn2kmpCall<R>(method: string, args: unknown[]): R;
            export function rn2kmpSetEmitter(emit: (name: string, event: unknown) => void): void;
            export function rn2kmpMount(
              name: string,
              element: HTMLElement,
              props: Record<string, unknown>,
              events: Record<string, (...args: any[]) => void>,
            ): (props: Record<string, unknown>) => void;
        """.trimIndent() + "\n"

        val RUNTIME = """
            private var emitter: dynamic = null

            @JsExport
            fun rn2kmpSetEmitter(emit: dynamic) {
                emitter = emit
            }

            private fun rn2kmpEmit(name: String, value: dynamic) {
                if (emitter != null) emitter(name, value)
            }

            private fun rn2kmpPromise(block: suspend () -> Any?): Promise<dynamic> = Promise { resolve, reject ->
                block.startCoroutine(Continuation(EmptyCoroutineContext) { result ->
                    result.fold({ resolve(rn2kmpWireToJs(it)) }, reject)
                })
            }

            private fun rn2kmpJsToWire(value: dynamic): Any? = when {
                value == null -> null
                js("Array.isArray(value)") as Boolean ->
                    (value.unsafeCast<Array<dynamic>>()).map { rn2kmpJsToWire(it) }
                jsTypeOf(value) == "object" -> {
                    val keys = js("Object.keys(value)").unsafeCast<Array<String>>()
                    keys.associateWith { rn2kmpJsToWire(value[it]) }
                }
                else -> value
            }

            private fun rn2kmpWireToJs(value: Any?): dynamic = when (value) {
                is Map<*, *> -> {
                    val objectValue = js("Object.create(null)")
                    value.forEach { (key, entry) -> objectValue[key as String] = rn2kmpWireToJs(entry) }
                    objectValue
                }
                is Iterable<*> -> value.map { rn2kmpWireToJs(it) }.toTypedArray()
                else -> value
            }
        """.trimIndent()
    }
}
