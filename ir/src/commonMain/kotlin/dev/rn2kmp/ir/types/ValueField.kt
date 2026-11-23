package dev.rn2kmp.ir.types

data class ValueField(
    val kotlinName: String,
    val exportedName: String,
    val type: Type,
    val isMutable: Boolean,
)
