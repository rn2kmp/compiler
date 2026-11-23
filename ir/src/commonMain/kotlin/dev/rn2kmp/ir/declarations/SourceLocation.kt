package dev.rn2kmp.ir.declarations

data class SourceLocation(
    val filePath: String,
    val line: Int?,
    val column: Int?,
)
