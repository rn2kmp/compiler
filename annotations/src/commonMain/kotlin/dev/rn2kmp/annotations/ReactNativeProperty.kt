package dev.rn2kmp.annotations

@Target(AnnotationTarget.PROPERTY)
annotation class ReactNativeProperty(
    val name: String = "",
)
