package dev.rn2kmp.ir.components

import kotlinx.serialization.Serializable

@Serializable
data class ComponentProp(
    val parameterName: String,
    val exportedName: String,
)
