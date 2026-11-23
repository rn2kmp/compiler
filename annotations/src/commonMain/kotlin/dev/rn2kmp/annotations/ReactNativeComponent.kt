package dev.rn2kmp.annotations

@Target(AnnotationTarget.FUNCTION)
annotation class ReactNativeComponent(
    val name: String = "",
)
