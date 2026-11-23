package dev.rn2kmp.ir.types

import kotlinx.serialization.Serializable

@Serializable
enum class KotlinTypeKind {
    CLASS,
    DATA_CLASS,
    ENUM,
    OBJECT,
    COMPANION_OBJECT,
    INTERFACE,
    VALUE_CLASS,
}
