package dev.rn2kmp.ir.types

sealed interface Type {
    data class Primitive(
        val kind: PrimitiveKind,
    ) : Type

    data class Nullable(
        val inner: Type,
    ) : Type

    data class Declared(
        val declarationId: String,
        val arguments: List<Type> = emptyList(),
    ) : Type

    data class Collection(
        val kind: CollectionKind,
        val arguments: List<Type>,
    ) : Type

    data class Function(
        val receiver: Type?,
        val parameters: List<Type>,
        val returnType: Type,
        val isSuspend: Boolean,
        val isComposable: Boolean,
    ) : Type

    data class TypeParameter(
        val parameterId: String,
    ) : Type

    data object Unit : Type

    data object Nothing : Type
}
