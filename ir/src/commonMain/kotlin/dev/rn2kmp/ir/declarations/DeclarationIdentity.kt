package dev.rn2kmp.ir.declarations

data class DeclarationIdentity(
    val id: String,
    val packageName: String,
    val kotlinName: String,
    val qualifiedName: String,
)
