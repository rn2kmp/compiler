package dev.rn2kmp.ir.callables

import kotlinx.serialization.Serializable

@Serializable
sealed interface CallableOwner {
    // Name the serializer companion to preserve the Companion owner subtype.
    companion object Serialization

    @Serializable
    data object TopLevel : CallableOwner

    @Serializable
    data class Object(
        val typeId: String,
    ) : CallableOwner

    @Serializable
    data class Companion(
        val typeId: String,
    ) : CallableOwner

    @Serializable
    data class Instance(
        val typeId: String,
    ) : CallableOwner
}
