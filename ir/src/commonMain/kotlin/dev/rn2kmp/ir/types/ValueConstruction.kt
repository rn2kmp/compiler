package dev.rn2kmp.ir.types

import dev.rn2kmp.ir.callables.Constructor
import kotlinx.serialization.Serializable

@Serializable
data class ValueConstruction(
    val constructor: Constructor,
    val fieldBindings: List<FieldBinding>,
)
