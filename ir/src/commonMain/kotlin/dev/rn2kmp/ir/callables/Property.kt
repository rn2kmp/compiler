package dev.rn2kmp.ir.callables

import dev.rn2kmp.ir.declarations.DeclarationIdentity
import dev.rn2kmp.ir.types.Type
import kotlinx.serialization.Serializable

@Serializable
data class Property(
    val identity: DeclarationIdentity,
    val exportedName: String,
    val owner: CallableOwner,
    val extensionReceiver: Type?,
    val type: Type,
    val isMutable: Boolean,
    val hasGetter: Boolean,
    val hasSetter: Boolean,
    /** Name of the Kotlin source file declaring a top-level property, without the `.kt` extension. */
    val sourceFileName: String? = null,
)
