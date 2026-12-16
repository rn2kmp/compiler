package dev.rn2kmp.ir.callables

import kotlinx.serialization.Serializable

/** A StateFlow declaration. The callable's return type is the element type. */
@Serializable
data class Flow(val callable: Callable, val isProperty: Boolean)
