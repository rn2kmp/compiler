package dev.rn2kmp.backend.android

import dev.rn2kmp.ir.bindings.Bindings
import dev.rn2kmp.ir.bindings.KotlinCode
import dev.rn2kmp.ir.bindings.Runtime
import dev.rn2kmp.ir.bindings.Shape
import dev.rn2kmp.ir.types.CollectionKind
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/**
 * Converts between Kotlin values and their JavaScript form on Android.
 *
 * The JavaScript form is what `ReadableMap.toHashMap()` and `ReadableArray.toArrayList()` produce:
 * `Double`, `Boolean`, `String`, `Map`, `List` and `null`. Numbers are always written as `Double`.
 */
internal class AndroidConversions(private val bindings: Bindings) {
    val kotlin = KotlinCode(bindings)

    /** Kotlin expression converting [expression] (JavaScript form, `Any?`) to [type]. */
    fun fromJs(type: Type, expression: String, depth: Int = 0): String =
        fromJs(bindings.shape(type), type, expression, depth)

    private fun fromJs(shape: Shape, type: Type, expression: String, depth: Int): String {
        val v = "v$depth"
        return when (shape) {
            is Shape.Primitive -> when (shape.kind) {
                PrimitiveKind.BOOLEAN -> "($expression as kotlin.Boolean)"
                PrimitiveKind.STRING -> "($expression as kotlin.String)"
                PrimitiveKind.CHAR -> "($expression as kotlin.String).single()"
                PrimitiveKind.BYTE -> "($expression as kotlin.Number).toInt().toByte()"
                PrimitiveKind.SHORT -> "($expression as kotlin.Number).toInt().toShort()"
                PrimitiveKind.INT -> "($expression as kotlin.Number).toInt()"
                PrimitiveKind.LONG -> "($expression as kotlin.Number).toLong()"
                PrimitiveKind.FLOAT -> "($expression as kotlin.Number).toFloat()"
                PrimitiveKind.DOUBLE -> "($expression as kotlin.Number).toDouble()"
                PrimitiveKind.UBYTE -> "($expression as kotlin.Number).toInt().toUByte()"
                PrimitiveKind.USHORT -> "($expression as kotlin.Number).toInt().toUShort()"
                PrimitiveKind.UINT -> "($expression as kotlin.Number).toLong().toUInt()"
                PrimitiveKind.ULONG -> "($expression as kotlin.Number).toLong().toULong()"
            }

            is Shape.Nullable -> "$expression?.let { $v -> ${fromJs(shape.innerType, v, depth + 1)} }"
            is Shape.Array -> {
                val mapped = "($expression as kotlin.collections.List<*>).map { $v -> ${
                    fromJs(
                        shape.elementType,
                        v,
                        depth + 1
                    )
                } }"
                when (shape.kind) {
                    CollectionKind.LIST -> mapped
                    CollectionKind.MUTABLE_LIST -> "$mapped.toMutableList()"
                    CollectionKind.SET -> "$mapped.toSet()"
                    CollectionKind.MUTABLE_SET -> "$mapped.toMutableSet()"
                    CollectionKind.ARRAY -> "$mapped.toTypedArray()"
                    else -> mapped
                }
            }

            is Shape.Dictionary -> {
                val mapped = "($expression as kotlin.collections.Map<*, *>).entries.associate { $v -> " +
                        "($v.key as kotlin.String) to ${fromJs(shape.valueType, "$v.value", depth + 1)} }"
                if (shape.kind == CollectionKind.MUTABLE_MAP) "$mapped.toMutableMap()" else mapped
            }

            is Shape.Value -> "${functionName("fromJs", shape.declaration)}($expression)"
            is Shape.Enum -> "${functionName("fromJs", shape.declaration)}($expression)"
            is Shape.Reference -> when (shape.declaration) {
                is TypeDeclaration.SingletonType -> kotlin.qualified(shape.declaration)
                else -> "(${Runtime.HANDLES}.get($expression as kotlin.String) as ${kotlin.type(type)})"
            }

            Shape.Void -> "kotlin.Unit"
        }
    }

    /** Kotlin expression converting [expression] of [type] to its JavaScript form. */
    fun toJs(type: Type, expression: String, depth: Int = 0): String =
        toJs(bindings.shape(type), expression, depth)

    private fun toJs(shape: Shape, expression: String, depth: Int): String {
        val v = "v$depth"
        return when (shape) {
            is Shape.Primitive -> when (shape.kind) {
                PrimitiveKind.BOOLEAN, PrimitiveKind.STRING -> expression
                PrimitiveKind.CHAR -> "$expression.toString()"
                PrimitiveKind.UBYTE, PrimitiveKind.USHORT, PrimitiveKind.UINT -> "$expression.toLong().toDouble()"
                else -> "$expression.toDouble()"
            }

            is Shape.Nullable -> "$expression?.let { $v -> ${toJs(shape.inner, v, depth + 1)} }"
            is Shape.Array -> "$expression.map { $v -> ${toJs(shape.element, v, depth + 1)} }"
            is Shape.Dictionary -> "$expression.mapValues { $v -> ${toJs(shape.value, "$v.value", depth + 1)} }"
            is Shape.Value -> "${functionName("toJs", shape.declaration)}($expression)"
            is Shape.Enum -> "${functionName("toJs", shape.declaration)}($expression)"
            is Shape.Reference -> when (shape.declaration) {
                // Singletons are resolved without a handle.
                is TypeDeclaration.SingletonType -> "\"\""
                else -> "${Runtime.HANDLES}.add($expression)"
            }

            Shape.Void -> "null"
        }
    }

    /** Converter functions for every value type and enum the bindings use. */
    fun converters(): String = buildString {
        bindings.module.enums.forEach { enum ->
            val type = kotlin.qualified(enum)
            appendLine()
            appendLine("internal fun ${functionName("fromJs", enum)}(value: Any?): $type = when (value as String) {")
            enum.entries.forEach { appendLine("    ${it.exportedName.kotlinString()} -> $type.${kotlin.name(it.kotlinName)}") }
            appendLine("    else -> throw IllegalArgumentException(\"Unknown ${enum.exportedName} entry '\$value'\")")
            appendLine("}")
            appendLine()
            appendLine("internal fun ${functionName("toJs", enum)}(value: $type): String = when (value) {")
            enum.entries.forEach { appendLine("    $type.${kotlin.name(it.kotlinName)} -> ${it.exportedName.kotlinString()}") }
            appendLine("}")
        }
        bindings.module.valueTypes.forEach { value ->
            val type = kotlin.qualified(value)
            val fields = value.fields.associateBy { it.kotlinName }
            appendLine()
            appendLine("internal fun ${functionName("fromJs", value)}(value: Any?): $type {")
            appendLine("    val map = value as Map<*, *>")
            appendLine("    return $type(")
            value.construction.fieldBindings.forEach { binding ->
                val field = fields.getValue(binding.fieldName)
                val read = fromJs(field.type, "map[${field.exportedName.kotlinString()}]", 0)
                appendLine("        ${kotlin.name(binding.parameterName)} = $read,")
            }
            appendLine("    )")
            appendLine("}")
            appendLine()
            appendLine("internal fun ${functionName("toJs", value)}(value: $type): Map<String, Any?> = mapOf(")
            value.fields.forEach { field ->
                appendLine(
                    "    ${field.exportedName.kotlinString()} to ${
                        toJs(
                            field.type,
                            "value.${kotlin.name(field.kotlinName)}"
                        )
                    },"
                )
            }
            appendLine(")")
        }
    }

    fun functionName(prefix: String, declaration: TypeDeclaration) =
        "rn2kmp" + prefix.replaceFirstChar { it.uppercase() } + declaration.identity.qualifiedName.replace('.', '_')
}

internal fun String.kotlinString() = "\"" + replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""

internal const val KOTLIN_HEADER =
    "// This file is generated by rn2kmp. Do not edit it: changes are lost on the next generation."
