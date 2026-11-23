package dev.rn2kmp.ir.callables

data class Constructor(
    val id: String,
    val parameters: List<Parameter>,
    val isPrimary: Boolean,
    val exportedName: String?,
)
