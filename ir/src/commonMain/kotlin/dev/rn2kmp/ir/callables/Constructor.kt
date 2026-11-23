package dev.rn2kmp.ir.callables

import kotlinx.serialization.Serializable

@Serializable
data class Constructor(
    val id: String,
    val parameters: List<Parameter>,
    val isPrimary: Boolean,
    val exportedName: String?,
)
