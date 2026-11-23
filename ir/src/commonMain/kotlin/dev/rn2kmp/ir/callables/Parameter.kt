package dev.rn2kmp.ir.callables

import dev.rn2kmp.ir.types.Type

data class Parameter(
    val kotlinName: String,
    val exportedName: String,
    val type: Type,
    val hasDefaultValue: Boolean,
    val isVararg: Boolean,
)
