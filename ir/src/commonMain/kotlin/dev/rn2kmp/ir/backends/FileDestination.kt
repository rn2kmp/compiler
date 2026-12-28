package dev.rn2kmp.ir.backends

enum class FileDestination {
    REACT_NATIVE_PACKAGE,
    KMP_COMMON_MAIN,
    KMP_ANDROID_MAIN,
    KMP_IOS_MAIN,
    KMP_JS_MAIN,

    /**
     * The KMP Gradle project directory itself. Unlike the other destinations, it is not a
     * generated-only directory and must never be cleaned before writing.
     */
    KMP_PROJECT,
}
