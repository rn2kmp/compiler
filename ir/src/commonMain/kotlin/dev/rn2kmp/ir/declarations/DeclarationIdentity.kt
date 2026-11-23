package dev.rn2kmp.ir.declarations

import kotlinx.serialization.Serializable

@Serializable
data class DeclarationIdentity(
    val id: String,
    val packageName: String,
    val kotlinName: String,
    val qualifiedName: String,
)
