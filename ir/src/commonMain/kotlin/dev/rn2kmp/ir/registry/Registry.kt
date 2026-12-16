package dev.rn2kmp.ir.registry

import dev.rn2kmp.ir.callables.Flow
import dev.rn2kmp.ir.callables.Function
import dev.rn2kmp.ir.callables.Property
import dev.rn2kmp.ir.components.Component
import dev.rn2kmp.ir.types.TypeDeclaration
import kotlinx.serialization.Serializable

@Serializable
data class Registry(
    val functions: List<Function>,
    val components: List<Component>,
    val types: List<TypeDeclaration>,
    val properties: List<Property>,
    val flows: List<Flow> = emptyList(),
)
