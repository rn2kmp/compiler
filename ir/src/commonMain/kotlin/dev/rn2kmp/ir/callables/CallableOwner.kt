package dev.rn2kmp.ir.callables

sealed interface CallableOwner {
    data object TopLevel : CallableOwner

    data class Object(
        val typeId: String,
    ) : CallableOwner

    data class Companion(
        val typeId: String,
    ) : CallableOwner

    data class Instance(
        val typeId: String,
    ) : CallableOwner
}
