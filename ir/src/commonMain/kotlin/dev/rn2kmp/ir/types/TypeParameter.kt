package dev.rn2kmp.ir.types

data class TypeParameter(
    val id: String,
    val name: String,
    val upperBounds: List<Type>,
)
