package dev.rn2kmp.ir.callables

import dev.rn2kmp.ir.declarations.DeclarationIdentity
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeParameter
import kotlinx.serialization.Serializable

@Serializable
data class Callable(
    val identity: DeclarationIdentity,
    val exportedName: String,
    val owner: CallableOwner,
    val extensionReceiver: Type?,
    val parameters: List<Parameter>,
    val returnType: Type,
    val isSuspend: Boolean,
    val typeParameters: List<TypeParameter>,
    /**
     * Name of the Kotlin source file declaring a top-level callable, without the `.kt` extension.
     * Platforms exposing top-level declarations through a file facade (Objective-C `<File>Kt`) need it.
     */
    val sourceFileName: String? = null,
)
