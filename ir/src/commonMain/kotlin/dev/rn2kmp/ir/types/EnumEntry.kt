package dev.rn2kmp.ir.types

import kotlinx.serialization.Serializable

@Serializable
data class EnumEntry(
    val kotlinName: String,
    val exportedName: String,
)
