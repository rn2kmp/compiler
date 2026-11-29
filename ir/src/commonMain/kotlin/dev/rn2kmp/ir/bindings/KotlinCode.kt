package dev.rn2kmp.ir.bindings

import dev.rn2kmp.ir.callables.Callable
import dev.rn2kmp.ir.callables.CallableOwner
import dev.rn2kmp.ir.types.CollectionKind
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/** Helpers to write Kotlin source referring to the declarations of a [Bindings] model. */
class KotlinCode(private val bindings: Bindings) {
    /** Fully qualified Kotlin type, usable in casts and lambda parameters. */
    fun type(type: Type): String = when (type) {
        is Type.Primitive -> "kotlin." + when (type.kind) {
            PrimitiveKind.BOOLEAN -> "Boolean"
            PrimitiveKind.BYTE -> "Byte"
            PrimitiveKind.SHORT -> "Short"
            PrimitiveKind.INT -> "Int"
            PrimitiveKind.LONG -> "Long"
            PrimitiveKind.FLOAT -> "Float"
            PrimitiveKind.DOUBLE -> "Double"
            PrimitiveKind.CHAR -> "Char"
            PrimitiveKind.STRING -> "String"
            PrimitiveKind.UBYTE -> "UByte"
            PrimitiveKind.USHORT -> "UShort"
            PrimitiveKind.UINT -> "UInt"
            PrimitiveKind.ULONG -> "ULong"
        }

        is Type.Nullable -> when (val inner = type.inner) {
            is Type.Function -> "(${type(inner)})?"
            else -> "${type(inner)}?"
        }

        is Type.Collection -> {
            val name = when (type.kind) {
                CollectionKind.LIST -> "kotlin.collections.List"
                CollectionKind.MUTABLE_LIST -> "kotlin.collections.MutableList"
                CollectionKind.SET -> "kotlin.collections.Set"
                CollectionKind.MUTABLE_SET -> "kotlin.collections.MutableSet"
                CollectionKind.MAP -> "kotlin.collections.Map"
                CollectionKind.MUTABLE_MAP -> "kotlin.collections.MutableMap"
                CollectionKind.ARRAY -> "kotlin.Array"
            }
            "$name<${type.arguments.joinToString(", ") { type(it) }}>"
        }

        is Type.Declared -> {
            val declaration = bindings.declaration(type.declarationId)
            val arguments =
                if (type.arguments.isEmpty()) "" else type.arguments.joinToString(", ", "<", ">") { type(it) }
            qualified(declaration) + arguments
        }

        is Type.Function -> {
            val receiver = type.receiver?.let { "${type(it)}." }.orEmpty()
            val suspend = if (type.isSuspend) "suspend " else ""
            "$suspend$receiver(${type.parameters.joinToString(", ") { type(it) }}) -> ${type(type.returnType)}"
        }

        is Type.TypeParameter -> throw BindingException("Type parameters cannot cross the bridge")
        Type.Unit -> "kotlin.Unit"
        Type.Nothing -> "kotlin.Nothing"
    }

    /** Fully qualified, escaped name of a declaration. */
    fun qualified(declaration: TypeDeclaration): String = qualified(declaration.identity.qualifiedName)

    fun qualified(qualifiedName: String): String = qualifiedName.split('.').joinToString(".") { name(it) }

    /** Type of a declaration used as a cast target: generic types are star-projected. */
    fun castType(declaration: TypeDeclaration): String {
        val parameters = when (declaration) {
            is TypeDeclaration.ReferenceType -> declaration.typeParameters.size
            is TypeDeclaration.ValueType -> declaration.typeParameters.size
            else -> 0
        }
        return qualified(declaration) + if (parameters == 0) "" else List(parameters) { "*" }.joinToString(
            ", ",
            "<",
            ">"
        )
    }

    /** Expression designating the owner object of a static callable, or `null` for top-level callables. */
    fun staticOwner(callable: Callable): String? = when (val owner = callable.owner) {
        CallableOwner.TopLevel -> null
        is CallableOwner.Object -> qualified(bindings.declaration(owner.typeId))
        is CallableOwner.Companion -> qualified(bindings.declaration(owner.typeId))
        is CallableOwner.Instance -> null
    }

    /**
     * Writes the call to a component composable from a view host, once React Native has set every prop.
     *
     * The host declares a `<prop>State` holding [Runtime.UNSET] until set, and an event property per event.
     * Parameters bound to their Kotlin default are omitted.
     */
    fun composableCall(component: ComponentBinding, indent: String): String = buildString {
        component.props.forEach { appendLine("${indent}val ${name(it.kotlinName)} = ${it.kotlinName}State.value") }
        val condition = component.props.joinToString(" && ") { "${name(it.kotlinName)} !== ${Runtime.UNSET}" }
        val body = if (condition.isEmpty()) indent else "$indent    "
        if (condition.isNotEmpty()) appendLine("${indent}if ($condition) {")
        val callable = component.callable
        val function = staticOwner(callable)?.let { "$it.${name(callable.identity.kotlinName)}" }
            ?: qualified(callable.identity.qualifiedName)
        appendLine("$body$function(")
        component.props.forEach {
            appendLine("$body    ${name(it.kotlinName)} = ${name(it.kotlinName)} as ${type(it.type)},")
        }
        component.events.forEach { event ->
            val parameters = event.function.parameters.indices.map { "p$it" }
            val arrow = if (parameters.isEmpty()) "" else "${parameters.joinToString(", ")} -> "
            appendLine(
                "$body    ${name(event.kotlinName)} = { $arrow${name(event.kotlinName)}(${
                    parameters.joinToString(
                        ", "
                    )
                }) },"
            )
        }
        appendLine("$body)")
        if (condition.isNotEmpty()) appendLine("$indent}")
    }

    /** Escapes a Kotlin identifier when it is a hard keyword. */
    fun name(name: String): String = if (name in keywords || !name.matches(identifier)) "`$name`" else name

    companion object {
        private val identifier = Regex("[A-Za-z_][A-Za-z0-9_]*")
        private val keywords = setOf(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is",
            "null", "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof",
            "val", "var", "when", "while",
        )
    }
}
