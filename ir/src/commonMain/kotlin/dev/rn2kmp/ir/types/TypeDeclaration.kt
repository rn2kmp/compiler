package dev.rn2kmp.ir.types

import dev.rn2kmp.ir.callables.Callable
import dev.rn2kmp.ir.callables.Constructor
import dev.rn2kmp.ir.callables.Property
import dev.rn2kmp.ir.declarations.DeclarationIdentity
import kotlinx.serialization.Serializable

@Serializable
sealed interface TypeDeclaration {
    val identity: DeclarationIdentity
    val exportedName: String
    val isExported: Boolean
    val kotlinKind: KotlinTypeKind

    @Serializable
    data class ValueType(
        override val identity: DeclarationIdentity,
        override val exportedName: String,
        override val kotlinKind: KotlinTypeKind,
        val typeParameters: List<TypeParameter>,
        val fields: List<ValueField>,
        val construction: ValueConstruction,
        val methods: List<Callable>,
        override val isExported: Boolean = true,
    ) : TypeDeclaration

    @Serializable
    data class ReferenceType(
        override val identity: DeclarationIdentity,
        override val exportedName: String,
        override val kotlinKind: KotlinTypeKind,
        val typeParameters: List<TypeParameter>,
        val constructors: List<Constructor>,
        val methods: List<Callable>,
        val properties: List<Property>,
        val companionId: String?,
        val superTypes: List<Type>,
        override val isExported: Boolean = true,
    ) : TypeDeclaration

    @Serializable
    data class SingletonType(
        override val identity: DeclarationIdentity,
        override val exportedName: String,
        override val kotlinKind: KotlinTypeKind,
        val methods: List<Callable>,
        val properties: List<Property>,
        override val isExported: Boolean = true,
    ) : TypeDeclaration

    @Serializable
    data class EnumType(
        override val identity: DeclarationIdentity,
        override val exportedName: String,
        override val kotlinKind: KotlinTypeKind,
        val entries: List<EnumEntry>,
        override val isExported: Boolean = true,
    ) : TypeDeclaration
}
