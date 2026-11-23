package dev.rn2kmp.annotations

@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CONSTRUCTOR)
annotation class ReactNativeFunction(
    val name: String = "",
)
