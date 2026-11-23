package dev.rn2kmp.ir.types

import kotlinx.serialization.Serializable

@Serializable
data class TypeParameter(
    val id: String,
    val name: String,
    val upperBounds: List<Type>,
)
