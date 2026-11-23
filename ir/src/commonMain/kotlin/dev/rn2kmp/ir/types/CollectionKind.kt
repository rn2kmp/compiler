package dev.rn2kmp.ir.types

import kotlinx.serialization.Serializable

@Serializable
enum class CollectionKind {
    LIST,
    MUTABLE_LIST,
    SET,
    MUTABLE_SET,
    MAP,
    MUTABLE_MAP,
    ARRAY,
}
