package dev.rn2kmp.ir.backends

/**
 * Settings shared by every backend.
 *
 * Paths are relative to the root of the generated React Native package.
 */
data class BackendConfiguration(
    /** npm name of the generated React Native package (e.g. `react-native-kmp`). */
    val packageName: String,
    /** Version of the generated React Native package, usually the KMP project version. */
    val packageVersion: String,
    /** Name of the TurboModule registered in React Native (e.g. `NativeKmp`). */
    val moduleName: String,
    /** Name of the React Native codegen library (e.g. `ReactNativeKmpSpec`). */
    val codegenName: String,
    /** JVM package of the generated React Native Android library (e.g. `me.nathanfallet.reactnativekmp`). */
    val androidNamespace: String,
    /** npm name of the package wrapping the KMP project, so autolinking finds its podspec. */
    val sharedPackageName: String,
    /** Path from the package root to the KMP Gradle project directory (the one with the podspec). */
    val kmpProjectDirectory: String,
)

/** CocoaPods name of the generated package, derived from its npm name (`@scope/name` becomes `scope-name`). */
val BackendConfiguration.podspecName: String
    get() = packageName.removePrefix("@").replace('/', '-')

/** Objective-C class of the TurboModule. */
val BackendConfiguration.moduleClassName: String
    get() = "RCT$moduleName"

/** Objective-C class of the Fabric view of a component. */
fun BackendConfiguration.componentClassName(componentName: String): String = "RCT${componentName}View"
