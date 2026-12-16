package dev.rn2kmp.backend.android

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.*
import dev.rn2kmp.ir.callables.Callable
import dev.rn2kmp.ir.callables.CallableOwner
import dev.rn2kmp.ir.callables.Property
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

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
    private val aliases = linkedMapOf<String, String>()

    /** Imports aliasing top-level extensions, which cannot be called with a qualified name. */
    val imports: List<String> get() = aliases.map { (qualified, alias) -> "${kotlin.qualified(qualified)} as $alias" }

    fun method(method: ModuleMethod): String = buildString {
        val parameters = method.parameters.map { "${kotlin.name(it.name)}: ${transportType(it)}" }
        val promise = if (method.isAsync) listOf("promise: Promise") else emptyList()
        val returnType = when {
            method.isAsync -> "Unit"
            method.returnType.isVoid() -> "Boolean"
            else -> returnTransportType(method.returnType)
        }
        appendLine("override fun ${kotlin.name(method.name)}(${(parameters + promise).joinToString(", ")}): $returnType {")
        val call = call(method)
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

    private fun call(method: ModuleMethod): String = when (val target = method.target) {
        is MethodTarget.Call -> invoke(target.callable, method, target.owner)
        is MethodTarget.Construct -> {
            val arguments = valueArguments(method)
            "${kotlin.qualified(target.type)}($arguments)"
        }

        is MethodTarget.Get -> access(target.property, method, target.owner, null)
        is MethodTarget.Set -> {
            val value = method.parameters.last() as BridgeParameter.Value
            access(target.property, method, target.owner, argument(value))
        }

        is MethodTarget.ObserveFlow -> observeFlow(method, target)
        MethodTarget.StopFlow -> "flowSubscriptions.stop(${argument(method.parameters.single())})"
        MethodTarget.Release -> buildString {
            if (bindings.registry.flows.isNotEmpty()) append("flowSubscriptions.release(handle!!); ")
            append("${Runtime.HANDLES}.remove(handle!!)")
        }
    }

    private fun observeFlow(method: ModuleMethod, target: MethodTarget.ObserveFlow): String {
        val callable = target.flow.callable
        val id = argument(method.parameters.first())
        val instance = method.parameters.filterIsInstance<BridgeParameter.Instance>().singleOrNull()
        val handle = instance?.let { kotlin.name(it.name) } ?: "null"
        val flow = if (target.flow.isProperty) {
            val dispatch = dispatch(callable.owner, method, target.owner)
            if (dispatch == null) kotlin.qualified(callable.identity.qualifiedName)
            else "$dispatch.${kotlin.name(callable.identity.kotlinName)}"
        } else {
            invoke(callable, method, target.owner)
        }
        val payload = conversions.toJs(callable.returnType, "(flowValue as ${kotlin.type(callable.returnType)})")
        val emit = "emit" + target.emitter.name.replaceFirstChar { it.uppercase() }
        return "flowSubscriptions.observe($id, $handle, $flow) { flowValue -> " +
                "$emit(rn2kmpToWritable(mapOf(\"callbackId\" to $id, \"value\" to $payload)) as WritableMap) }"
    }

    private fun invoke(callable: Callable, method: ModuleMethod, owner: TypeDeclaration?): String {
        val name = kotlin.name(callable.identity.kotlinName)
        val arguments = valueArguments(method)
        val receiver =
            method.parameters.filterIsInstance<BridgeParameter.Receiver>().firstOrNull()?.let { argument(it) }
        val dispatch = dispatch(callable.owner, method, owner)
        return when {
            receiver == null && dispatch == null -> "${kotlin.qualified(callable.identity.qualifiedName)}($arguments)"
            receiver == null -> "$dispatch.$name($arguments)"
            dispatch == null -> "($receiver).${alias(callable.identity.qualifiedName)}($arguments)"
            else -> "with($dispatch) { ($receiver).$name($arguments) }"
        }
    }

    private fun access(property: Property, method: ModuleMethod, owner: TypeDeclaration?, value: String?): String {
        val name = kotlin.name(property.identity.kotlinName)
        val receiver =
            method.parameters.filterIsInstance<BridgeParameter.Receiver>().firstOrNull()?.let { argument(it) }
        val dispatch = dispatch(property.owner, method, owner)
        val assignment = value?.let { " = $it" }.orEmpty()
        return when {
            receiver == null && dispatch == null -> "${kotlin.qualified(property.identity.qualifiedName)}$assignment"
            receiver == null -> "$dispatch.$name$assignment"
            dispatch == null -> "($receiver).${alias(property.identity.qualifiedName)}$assignment"
            else -> "with($dispatch) { ($receiver).$name$assignment }"
        }
    }

    /** Expression of the object a member is called on, or `null` for top-level members. */
    private fun dispatch(owner: CallableOwner, method: ModuleMethod, declaration: TypeDeclaration?): String? =
        when (owner) {
            CallableOwner.TopLevel -> null
            is CallableOwner.Object, is CallableOwner.Companion -> kotlin.qualified(bindings.declaration(owner.typeIdOf()))
            is CallableOwner.Instance -> {
                val instance = method.parameters.filterIsInstance<BridgeParameter.Instance>().single()
                val shape = bindings.shape(Type.Declared(instance.declaration.identity.id))
                if (shape is Shape.Reference && declaration != null && declaration !is TypeDeclaration.SingletonType) {
                    "(${Runtime.HANDLES}.get(${kotlin.name(instance.name)}!!) as ${kotlin.castType(declaration)})"
                } else {
                    "(${argument(instance)})"
                }
            }
        }

    private fun CallableOwner.typeIdOf(): String = when (this) {
        is CallableOwner.Object -> typeId
        is CallableOwner.Companion -> typeId
        is CallableOwner.Instance -> typeId
        CallableOwner.TopLevel -> error("Top-level callables have no owner")
    }

    private fun alias(qualifiedName: String): String =
        aliases.getOrPut(qualifiedName) { "rn2kmpExtension${aliases.size}" }

    private fun valueArguments(method: ModuleMethod): String = method.parameters.mapNotNull { parameter ->
        when (parameter) {
            is BridgeParameter.Value -> {
                val spread = if (parameter.isVararg) "*" else ""
                "${kotlin.name(parameter.kotlinName)} = $spread${argument(parameter)}"
            }

            is BridgeParameter.Callback -> "${kotlin.name(parameter.kotlinName)} = ${callback(parameter)}"
            else -> null
        }
    }.joinToString(", ")

    /** Kotlin value of a parameter, converted from its transport type. */
    fun argument(parameter: BridgeParameter): String {
        val name = kotlin.name(parameter.name)
        return when (parameter) {
            is BridgeParameter.Instance -> conversions.fromJs(
                Type.Declared(parameter.declaration.identity.id),
                jsValue(name, Type.Declared(parameter.declaration.identity.id))
            )

            is BridgeParameter.Receiver -> conversions.fromJs(parameter.type, jsValue(name, parameter.type))
            is BridgeParameter.Value -> {
                if (parameter.isVararg) {
                    val element = (parameter.type as Type.Collection).arguments.single()
                    val list = Type.Collection(dev.rn2kmp.ir.types.CollectionKind.LIST, listOf(element))
                    val values = conversions.fromJs(list, jsValue(name, list))
                    "$values.${varargArray(element)}()"
                } else {
                    conversions.fromJs(parameter.type, jsValue(name, parameter.type))
                }
            }

            is BridgeParameter.Callback -> callback(parameter)
            is BridgeParameter.Handle -> "$name!!"
        }
    }

    private fun varargArray(element: Type): String = when ((element as? Type.Primitive)?.kind) {
        PrimitiveKind.BOOLEAN -> "toBooleanArray"
        PrimitiveKind.BYTE -> "toByteArray"
        PrimitiveKind.SHORT -> "toShortArray"
        PrimitiveKind.INT -> "toIntArray"
        PrimitiveKind.LONG -> "toLongArray"
        PrimitiveKind.FLOAT -> "toFloatArray"
        PrimitiveKind.DOUBLE -> "toDoubleArray"
        PrimitiveKind.CHAR -> "toCharArray"
        PrimitiveKind.UBYTE -> "toUByteArray"
        PrimitiveKind.USHORT -> "toUShortArray"
        PrimitiveKind.UINT -> "toUIntArray"
        PrimitiveKind.ULONG -> "toULongArray"
        else -> "toTypedArray"
    }

    /** Reads a transport parameter as the JavaScript form expected by the converters. */
    private fun jsValue(name: String, type: Type): String = when (transport(type)) {
        Transport.MAP -> "$name?.toHashMap()"
        Transport.ARRAY -> "$name?.toArrayList()"
        else -> name
    }

    private fun callback(parameter: BridgeParameter.Callback): String {
        val emitter = parameter.emitter
        val arguments = emitter.fields.mapIndexed { index, field -> "p$index: ${kotlin.type(field.type)}" }
        val payload = (listOf("\"callbackId\" to callbackId") + emitter.fields.mapIndexed { index, field ->
            "${field.name.kotlinString()} to ${conversions.toJs(field.type, "p$index")}"
        }).joinToString(", ")
        val emit =
            "emit${emitter.name.replaceFirstChar { it.uppercase() }}(rn2kmpToWritable(mapOf($payload)) as WritableMap)"
        val lambda = "{ ${arguments.joinToString(", ")}${if (arguments.isEmpty()) "" else " ->"} $emit }"
        val name = kotlin.name(parameter.name)
        return if (parameter.isNullable) "$name?.let { callbackId -> $lambda }" else "$name!!.let { callbackId -> $lambda }"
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
