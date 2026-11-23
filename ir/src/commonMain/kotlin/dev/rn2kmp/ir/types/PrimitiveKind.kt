package dev.rn2kmp.ir.types

import kotlinx.serialization.Serializable

@Serializable
enum class PrimitiveKind {
    BOOLEAN,
    BYTE,
    SHORT,
    INT,
    LONG,
    FLOAT,
    DOUBLE,
    CHAR,
    STRING,
    UBYTE,
    USHORT,
    UINT,
    ULONG,
}
