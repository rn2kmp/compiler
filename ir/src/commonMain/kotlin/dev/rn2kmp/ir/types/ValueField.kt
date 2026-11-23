package dev.rn2kmp.ir.types

import kotlinx.serialization.Serializable

@Serializable
data class ValueField(
    val kotlinName: String,
    val exportedName: String,
    val type: Type,
    val isMutable: Boolean,
)
