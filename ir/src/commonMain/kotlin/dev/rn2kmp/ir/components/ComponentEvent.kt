package dev.rn2kmp.ir.components

import kotlinx.serialization.Serializable

@Serializable
data class ComponentEvent(
    val parameterName: String,
    val exportedName: String,
)
