package dev.rn2kmp.ir.types

import kotlinx.serialization.Serializable

@Serializable
data class FieldBinding(
    val parameterName: String,
    val fieldName: String,
)
