package dev.rn2kmp.ir.components

sealed interface ComponentParameterBinding {
    val parameterName: String

    data class Prop(
        override val parameterName: String,
        val exportedName: String,
    ) : ComponentParameterBinding

    data class Event(
        override val parameterName: String,
        val exportedName: String,
    ) : ComponentParameterBinding

    data class UseDefault(
        override val parameterName: String,
    ) : ComponentParameterBinding
}
