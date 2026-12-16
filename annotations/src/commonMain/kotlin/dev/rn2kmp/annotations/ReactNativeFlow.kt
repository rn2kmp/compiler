package dev.rn2kmp.annotations

/** Exposes a read-only StateFlow as a generated React hook. */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
annotation class ReactNativeFlow(val name: String = "")
