package dev.rn2kmp.ir.bindings

import dev.rn2kmp.ir.callables.Callable
import dev.rn2kmp.ir.callables.CallableOwner
import dev.rn2kmp.ir.callables.Property
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/** Emits the Kotlin call shared by the Android and JavaScript transports. */
class KotlinInvocation(
    private val bindings: Bindings,
    private val conversions: WireConversions,
    private val jsValue: (String, Type) -> String,
    private val emit: (String, String) -> String,
) {
    private val kotlin = conversions.kotlin
    private val aliases = linkedMapOf<String, String>()

    /** Imports aliasing top-level extensions, which cannot be called with a qualified name. */
    val imports: List<String> get() = aliases.map { (qualified, alias) -> "${kotlin.qualified(qualified)} as $alias" }

    fun call(method: ModuleMethod): String = when (val target = method.target) {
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
        return "flowSubscriptions.observe($id, $handle, $flow) { flowValue -> " +
                emit(target.emitter.name, "mapOf(\"callbackId\" to $id, \"value\" to $payload)") + " }"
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

    private fun callback(parameter: BridgeParameter.Callback): String {
        val emitter = parameter.emitter
        val arguments = emitter.fields.mapIndexed { index, field -> "p$index: ${kotlin.type(field.type)}" }
        val payload = (listOf("\"callbackId\" to callbackId") + emitter.fields.mapIndexed { index, field ->
            "${field.name.kotlinString()} to ${conversions.toJs(field.type, "p$index")}"
        }).joinToString(", ")
        val delivery = emit(emitter.name, "mapOf($payload)")
        val lambda = "{ ${arguments.joinToString(", ")}${if (arguments.isEmpty()) "" else " ->"} $delivery }"
        val name = kotlin.name(parameter.name)
        return if (parameter.isNullable) "$name?.let { callbackId -> $lambda }" else "$name!!.let { callbackId -> $lambda }"
    }
}
