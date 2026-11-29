package dev.rn2kmp.ir.types

import kotlinx.serialization.Serializable

@Serializable
sealed interface Type {
    @Serializable
    data class Primitive(
        val kind: PrimitiveKind,
    ) : Type

    @Serializable
    data class Nullable(
        val inner: Type,
    ) : Type

    @Serializable
    data class Declared(
        val declarationId: String,
        val arguments: List<Type> = emptyList(),
    ) : Type

    @Serializable
    data class Collection(
        val kind: CollectionKind,
        val arguments: List<Type>,
    ) : Type

    @Serializable
    data class Function(
        val receiver: Type?,
        val parameters: List<Type>,
        val returnType: Type,
        val isSuspend: Boolean,
        val isComposable: Boolean,
        /** Declared parameter names (`(id: String) -> Unit`), `null` where the Kotlin type omits them. */
        val parameterNames: List<String?> = parameters.map { null },
    ) : Type

    @Serializable
    data class TypeParameter(
        val parameterId: String,
    ) : Type

    @Serializable
    data object Unit : Type

    @Serializable
    data object Nothing : Type
}
