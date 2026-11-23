package dev.rn2kmp.ir.types

import dev.rn2kmp.ir.callables.Callable
import dev.rn2kmp.ir.callables.Constructor
import dev.rn2kmp.ir.callables.Property
import dev.rn2kmp.ir.declarations.DeclarationIdentity

sealed interface TypeDeclaration {
    val identity: DeclarationIdentity
    val exportedName: String
    val kotlinKind: KotlinTypeKind

    data class ValueType(
        override val identity: DeclarationIdentity,
        override val exportedName: String,
        override val kotlinKind: KotlinTypeKind,
        val typeParameters: List<TypeParameter>,
        val fields: List<ValueField>,
        val construction: ValueConstruction,
        val methods: List<Callable>,
    ) : TypeDeclaration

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
    ) : TypeDeclaration

    data class SingletonType(
        override val identity: DeclarationIdentity,
        override val exportedName: String,
        override val kotlinKind: KotlinTypeKind,
        val methods: List<Callable>,
        val properties: List<Property>,
    ) : TypeDeclaration

    data class EnumType(
        override val identity: DeclarationIdentity,
        override val exportedName: String,
        override val kotlinKind: KotlinTypeKind,
        val entries: List<EnumEntry>,
    ) : TypeDeclaration
}
