package dev.rn2kmp.ir.callables

import kotlinx.serialization.Serializable

@Serializable
data class Function(
    val callable: Callable,
)
