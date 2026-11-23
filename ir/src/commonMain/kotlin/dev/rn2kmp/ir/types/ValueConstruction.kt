package dev.rn2kmp.ir.types

import dev.rn2kmp.ir.callables.Constructor

data class ValueConstruction(
    val constructor: Constructor,
    val fieldBindings: List<FieldBinding>,
)
