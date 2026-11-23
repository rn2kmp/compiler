package dev.rn2kmp.ir.components

import kotlinx.serialization.Serializable

@Serializable
sealed interface ComponentParameterBinding {
    val parameterName: String

    @Serializable
    data class Prop(
        override val parameterName: String,
        val exportedName: String,
    ) : ComponentParameterBinding

    @Serializable
    data class Event(
        override val parameterName: String,
        val exportedName: String,
    ) : ComponentParameterBinding

    @Serializable
    data class UseDefault(
        override val parameterName: String,
    ) : ComponentParameterBinding
}
