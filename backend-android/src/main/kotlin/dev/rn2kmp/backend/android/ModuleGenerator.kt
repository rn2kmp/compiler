package dev.rn2kmp.backend.android

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.*
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type

/**
 * Generates the Android TurboModule implementing the codegen spec, the conversion helpers and
 * the React package registering the module and the view managers.
 */
class ModuleGenerator : Backend<AndroidBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: AndroidBackendConfiguration,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val conversions = AndroidConversions(bindings)
        val common = configuration.common
        val directory = "android/src/main/java/${common.androidNamespace.replace('.', '/')}"
        return listOf(
            GeneratedFile(
                "$directory/${common.moduleName}Module.kt",
                module(bindings, conversions, configuration),
                FileDestination.REACT_NATIVE_PACKAGE
            ),
            GeneratedFile(
                "$directory/Rn2KmpConversions.kt",
                conversionsFile(conversions, configuration),
                FileDestination.REACT_NATIVE_PACKAGE
            ),
            GeneratedFile(
                "$directory/${common.moduleName}Package.kt",
                packageFile(bindings, configuration),
                FileDestination.REACT_NATIVE_PACKAGE
            ),
        )
    }

    private fun module(
        bindings: Bindings,
        conversions: AndroidConversions,
        configuration: AndroidBackendConfiguration,
    ): String {
        val common = configuration.common
        val calls = CallWriter(bindings, conversions)
        val methods = bindings.module.methods.map { calls.method(it) }
        return buildString {
            appendLine(KOTLIN_HEADER)
            appendLine("@file:OptIn(ExperimentalUnsignedTypes::class)")
            appendLine("@file:Suppress(\"UNCHECKED_CAST\", \"RedundantVisibilityModifier\", \"UNUSED_PARAMETER\")")
            appendLine()
            appendLine("package ${common.androidNamespace}")
            appendLine()
            appendLine("import com.facebook.react.bridge.Promise")
            appendLine("import com.facebook.react.bridge.ReactApplicationContext")
            appendLine("import com.facebook.react.bridge.ReadableArray")
            appendLine("import com.facebook.react.bridge.ReadableMap")
            appendLine("import com.facebook.react.bridge.WritableArray")
            appendLine("import com.facebook.react.bridge.WritableMap")
            calls.imports.forEach { appendLine("import $it") }
            appendLine()
            appendLine("class ${common.moduleName}Module(")
            appendLine("    context: ReactApplicationContext,")
            appendLine(") : ${common.moduleName}Spec(context) {")
            if (bindings.registry.flows.isNotEmpty()) {
                appendLine("    private val flowSubscriptions = ${Runtime.FLOWS}()")
                appendLine()
                appendLine("    override fun invalidate() {")
                appendLine("        flowSubscriptions.invalidate()")
                appendLine("        super.invalidate()")
                appendLine("    }")
                appendLine()
            }
            appendLine("    override fun getName(): String = NAME")
            methods.forEach {
                appendLine()
                append(it.prependIndent("    ").lines().joinToString("\n") { line -> line.ifBlank { "" } })
                appendLine()
            }
            appendLine()
            appendLine("    companion object {")
            appendLine("        const val NAME = ${common.moduleName.kotlinString()}")
            appendLine("    }")
            appendLine("}")
        }
    }

    private fun conversionsFile(conversions: AndroidConversions, configuration: AndroidBackendConfiguration) =
        buildString {
            appendLine(KOTLIN_HEADER)
            appendLine("@file:Suppress(\"UNCHECKED_CAST\", \"unused\")")
            appendLine()
            appendLine("package ${configuration.common.androidNamespace}")
            appendLine()
            appendLine("import com.facebook.react.bridge.Arguments")
            appendLine("import com.facebook.react.bridge.Dynamic")
            appendLine("import com.facebook.react.bridge.Promise")
            appendLine("import com.facebook.react.bridge.ReadableType")
            appendLine("import com.facebook.react.bridge.WritableArray")
            appendLine("import com.facebook.react.bridge.WritableMap")
            appendLine("import kotlin.coroutines.Continuation")
            appendLine("import kotlin.coroutines.EmptyCoroutineContext")
            appendLine("import kotlin.coroutines.startCoroutine")
            appendLine()
            appendLine(RUNTIME)
            append(conversions.converters())
        }

    private fun packageFile(bindings: Bindings, configuration: AndroidBackendConfiguration): String {
        val module = "${configuration.common.moduleName}Module"
        return """
            |$KOTLIN_HEADER
            |package ${configuration.common.androidNamespace}
            |
            |import com.facebook.react.BaseReactPackage
            |import com.facebook.react.bridge.NativeModule
            |import com.facebook.react.bridge.ReactApplicationContext
            |import com.facebook.react.module.model.ReactModuleInfo
            |import com.facebook.react.module.model.ReactModuleInfoProvider
            |import com.facebook.react.uimanager.ViewManager
            |
            |class ${configuration.common.moduleName}Package : BaseReactPackage() {
            |    override fun getModule(name: String, reactContext: ReactApplicationContext): NativeModule? =
            |        if (name == $module.NAME) $module(reactContext) else null
            |
            |    override fun createViewManagers(reactContext: ReactApplicationContext): List<ViewManager<*, *>> =
            |        listOf(${bindings.components.joinToString(", ") { "${it.name}Manager()" }})
            |
            |    override fun getReactModuleInfoProvider() = ReactModuleInfoProvider {
            |        mapOf(
            |            $module.NAME to ReactModuleInfo(
            |                $module.NAME,
            |                $module::class.java.name,
            |                false, // canOverrideExistingModule
            |                false, // needsEagerInit
            |                false, // isCxxModule
            |                true, // isTurboModule
            |            )
            |        )
            |    }
            |}
            |""".trimMargin()
    }

    private companion object {
        val RUNTIME = """
            /** Converts the JavaScript form of a value (see `AndroidConversions`) to a React Native writable. */
            internal fun rn2kmpToWritable(value: Any?): Any? = when (value) {
                is Map<*, *> -> Arguments.createMap().also { map ->
                    value.forEach { (key, item) -> rn2kmpPut(map, key as String, item) }
                }

                is Iterable<*> -> Arguments.createArray().also { array -> value.forEach { rn2kmpPush(array, it) } }
                is Number -> value.toDouble()
                else -> value
            }

            private fun rn2kmpPut(map: WritableMap, key: String, value: Any?) {
                when (val writable = rn2kmpToWritable(value)) {
                    null -> map.putNull(key)
                    is Boolean -> map.putBoolean(key, writable)
                    is Double -> map.putDouble(key, writable)
                    is String -> map.putString(key, writable)
                    is WritableMap -> map.putMap(key, writable)
                    is WritableArray -> map.putArray(key, writable)
                    else -> throw IllegalArgumentException("Unsupported value ${'$'}writable")
                }
            }

            private fun rn2kmpPush(array: WritableArray, value: Any?) {
                when (val writable = rn2kmpToWritable(value)) {
                    null -> array.pushNull()
                    is Boolean -> array.pushBoolean(writable)
                    is Double -> array.pushDouble(writable)
                    is String -> array.pushString(writable)
                    is WritableMap -> array.pushMap(writable)
                    is WritableArray -> array.pushArray(writable)
                    else -> throw IllegalArgumentException("Unsupported value ${'$'}writable")
                }
            }

            /** Converts an `UnsafeMixed` prop to the JavaScript form of a value. */
            internal fun rn2kmpFromDynamic(value: Dynamic?): Any? = when {
                value == null || value.isNull -> null
                else -> when (value.type) {
                    ReadableType.Null -> null
                    ReadableType.Boolean -> value.asBoolean()
                    ReadableType.Number -> value.asDouble()
                    ReadableType.String -> value.asString()
                    ReadableType.Map -> value.asMap()?.toHashMap()
                    ReadableType.Array -> value.asArray()?.toArrayList()
                }
            }

            /**
             * Runs a suspending call and settles [promise] with its result.
             *
             * It starts on the calling thread without a dispatcher, like a call from Kotlin would.
             */
            internal fun rn2kmpLaunch(promise: Promise, block: suspend () -> Any?) {
                block.startCoroutine(Continuation(EmptyCoroutineContext) { result ->
                    result.fold(
                        onSuccess = { promise.resolve(rn2kmpToWritable(it)) },
                        onFailure = { promise.reject("rn2kmp", it.message ?: it.toString(), it) },
                    )
                })
            }
        """.trimIndent()
    }
}

/** Writes the overrides of the codegen spec calling Kotlin. */
internal class CallWriter(private val bindings: Bindings, private val conversions: AndroidConversions) {
    private val kotlin = conversions.kotlin
    private val invocation = KotlinInvocation(bindings, conversions, ::jsValue) { name, payload ->
        "emit${name.replaceFirstChar { it.uppercase() }}(rn2kmpToWritable($payload) as WritableMap)"
    }
    val imports: List<String> get() = invocation.imports

    fun method(method: ModuleMethod): String = buildString {
        val parameters = method.parameters.map { "${kotlin.name(it.name)}: ${transportType(it)}" }
        val promise = if (method.isAsync) listOf("promise: Promise") else emptyList()
        val returnType = when {
            method.isAsync -> "Unit"
            method.returnType.isVoid() -> "Boolean"
            else -> returnTransportType(method.returnType)
        }
        appendLine("override fun ${kotlin.name(method.name)}(${(parameters + promise).joinToString(", ")}): $returnType {")
        val call = invocation.call(method)
        when {
            method.isAsync && method.returnType.isVoid() -> appendLine("    rn2kmpLaunch(promise) { $call; null }")
            method.isAsync -> appendLine("    rn2kmpLaunch(promise) { ${conversions.toJs(method.returnType, call)} }")
            method.returnType.isVoid() -> {
                appendLine("    $call")
                appendLine("    return true")
            }

            else -> appendLine(
                "    return rn2kmpToWritable(${
                    conversions.toJs(
                        method.returnType,
                        call
                    )
                }) as $returnType"
            )
        }
        append("}")
    }

    /** Reads a transport parameter as the JavaScript form expected by the converters. */
    private fun jsValue(name: String, type: Type): String = when (transport(type)) {
        Transport.MAP -> "$name?.toHashMap()"
        Transport.ARRAY -> "$name?.toArrayList()"
        else -> name
    }

    private enum class Transport { NUMBER, BOOLEAN, STRING, MAP, ARRAY }

    private fun transport(type: Type): Transport = when (val shape = bindings.shape(type)) {
        is Shape.Nullable -> transport(shape.innerType)
        is Shape.Primitive -> when (shape.kind) {
            PrimitiveKind.BOOLEAN -> Transport.BOOLEAN
            PrimitiveKind.STRING, PrimitiveKind.CHAR -> Transport.STRING
            else -> Transport.NUMBER
        }

        is Shape.Enum, is Shape.Reference -> Transport.STRING
        is Shape.Value, is Shape.Dictionary -> Transport.MAP
        is Shape.Array -> Transport.ARRAY
        Shape.Void -> Transport.STRING
    }

    private fun transportType(parameter: BridgeParameter): String = when (parameter) {
        is BridgeParameter.Instance -> transportType(Type.Declared(parameter.declaration.identity.id))
        is BridgeParameter.Receiver -> transportType(parameter.type)
        is BridgeParameter.Value -> transportType(parameter.type)
        is BridgeParameter.Callback, is BridgeParameter.Handle -> "String?"
    }

    private fun transportType(type: Type): String {
        val nullable = type is Type.Nullable
        return when (transport(type)) {
            Transport.NUMBER -> if (nullable) "Double?" else "Double"
            Transport.BOOLEAN -> if (nullable) "Boolean?" else "Boolean"
            Transport.STRING -> "String?"
            Transport.MAP -> "ReadableMap?"
            Transport.ARRAY -> "ReadableArray?"
        }
    }

    private fun returnTransportType(type: Type): String = when (transport(type)) {
        Transport.MAP -> "WritableMap?"
        Transport.ARRAY -> "WritableArray?"
        else -> transportType(type)
    }
}

internal fun Type.isVoid() = this == Type.Unit || this == Type.Nothing
