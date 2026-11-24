package dev.rn2kmp.ir.backends

data class GeneratedFile(
    val relativePath: String,
    val content: String,
    val destination: FileDestination,
)
