package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.bindings.Bindings
import dev.rn2kmp.ir.bindings.Shape
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/** Maps Kotlin types to the TypeScript types of the codegen specs and of the public API. */
internal class TypeScriptTypes(private val bindings: Bindings) {
    /** Type in the TurboModule spec. References travel as string handles. */
    fun spec(type: Type): String = spec(bindings.shape(type))

    fun spec(shape: Shape): String = when (shape) {
        is Shape.Primitive -> primitive(shape.kind)
        is Shape.Nullable -> "${spec(shape.inner)} | null"
        is Shape.Array -> "Array<${spec(shape.element)}>"
        is Shape.Dictionary -> "{ [key: string]: ${spec(shape.value)} }"
        is Shape.Value -> shape.declaration.exportedName
        is Shape.Enum -> shape.declaration.exportedName
        is Shape.Reference -> "string"
        Shape.Void -> "void"
    }

    /** Type in the public API. */
    fun public(type: Type): String = public(bindings.shape(type))

    fun public(shape: Shape): String = when (shape) {
        is Shape.Primitive -> primitive(shape.kind)
        is Shape.Nullable -> "${public(shape.inner)} | null"
        is Shape.Array -> "Array<${public(shape.element)}>"
        is Shape.Dictionary -> "{ [key: string]: ${public(shape.value)} }"
        is Shape.Value -> shape.declaration.exportedName
        is Shape.Enum -> shape.declaration.exportedName
        is Shape.Reference -> when (shape.declaration) {
            is TypeDeclaration.SingletonType -> "typeof ${shape.declaration.exportedName}"
            else -> shape.declaration.exportedName
        }

        Shape.Void -> "void"
    }

    private fun primitive(kind: PrimitiveKind) = when (kind) {
        PrimitiveKind.BOOLEAN -> "boolean"
        PrimitiveKind.CHAR, PrimitiveKind.STRING -> "string"
        else -> "number"
    }

    /** Whether values of this type differ between the spec and the public API. */
    fun needsConversion(type: Type): Boolean = needsConversion(bindings.shape(type), mutableSetOf())

    private fun needsConversion(shape: Shape, visiting: MutableSet<String>): Boolean = when (shape) {
        is Shape.Primitive, is Shape.Enum, Shape.Void -> false
        is Shape.Nullable -> needsConversion(shape.inner, visiting)
        is Shape.Array -> needsConversion(shape.element, visiting)
        is Shape.Dictionary -> needsConversion(shape.value, visiting)
        is Shape.Reference -> true
        is Shape.Value -> visiting.add(shape.declaration.identity.id) &&
                shape.declaration.fields.any { needsConversion(bindings.shape(it.type), visiting) }
    }

    /** Expression converting [expression] from the public API to the spec. */
    fun toNative(type: Type, expression: String): String = toNative(bindings.shape(type), expression)

    fun toNative(shape: Shape, expression: String): String {
        if (!needsConversion(shape, mutableSetOf())) return expression
        return when (shape) {
            is Shape.Nullable -> "rn2kmpNullable($expression, (v) => ${toNative(shape.inner, "v")})"
            is Shape.Array -> "Array.from($expression, (v) => ${toNative(shape.element, "v")})"
            is Shape.Dictionary -> "rn2kmpRecord($expression, (v) => ${toNative(shape.value, "v")})"
            is Shape.Value -> "toNative${shape.declaration.exportedName}($expression)"
            is Shape.Reference -> when (shape.declaration) {
                // Singletons are resolved natively, without a handle.
                is TypeDeclaration.SingletonType -> "\"\""
                else -> "$expression.handle"
            }

            else -> expression
        }
    }

    /** Expression converting [expression] from the spec to the public API. */
    fun fromNative(type: Type, expression: String): String = fromNative(bindings.shape(type), expression)

    fun fromNative(shape: Shape, expression: String): String {
        if (!needsConversion(shape, mutableSetOf())) return expression
        return when (shape) {
            is Shape.Nullable -> "rn2kmpNullable($expression, (v) => ${fromNative(shape.inner, "v")})"
            is Shape.Array -> "Array.from($expression, (v) => ${fromNative(shape.element, "v")})"
            is Shape.Dictionary -> "rn2kmpRecord($expression, (v) => ${fromNative(shape.value, "v")})"
            is Shape.Value -> "fromNative${shape.declaration.exportedName}($expression)"
            is Shape.Reference -> when (shape.declaration) {
                is TypeDeclaration.SingletonType -> shape.declaration.exportedName
                else -> "new ${shape.declaration.exportedName}($expression)"
            }

            else -> expression
        }
    }
}

internal fun String.capitalized() = replaceFirstChar { it.uppercase() }

internal fun String.quoted() = "'" + replace("\\", "\\\\").replace("'", "\\'") + "'"

internal const val GENERATED_HEADER =
    "// This file is generated by rn2kmp. Do not edit it: changes are lost on the next generation."
