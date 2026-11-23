package dev.rn2kmp.annotations

@Target(AnnotationTarget.CLASS)
annotation class ReactNativeClass(
    val name: String = "",
)
