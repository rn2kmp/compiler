package dev.rn2kmp.backend.android

import dev.rn2kmp.ir.backends.BackendConfiguration
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.registry.Registry
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class AndroidBackendTest {
    private val registry = Json.decodeFromString<Registry>(
        javaClass.getResource("/sample-registry.json")!!.readText()
    )

    private val configuration = AndroidBackendConfiguration(
        common = BackendConfiguration(
            packageName = "react-native-kmp",
            packageVersion = "1.0.0",
            moduleName = "NativeKmp",
            codegenName = "ReactNativeKmpSpec",
            androidNamespace = "me.nathanfallet.reactnativekmp",
            sharedPackageName = "react-native-kmp-shared",
            kmpProjectDirectory = "../../..",
        ),
        kmpArtifact = "me.nathanfallet.kmp:shared:1.0.0",
        kmpRootDirectory = "../../../..",
        kmpProjectPath = ":shared",
        mavenRepositoryDirectory = "../../react-native-kmp-maven",
        publishTasks = listOf("publishAllPublicationsToReactNativeKmpRepository", "exportAndroidArtifacts"),
    )

    private val files = AndroidBackend().generate(registry, configuration)
        .associateBy { it.destination to it.relativePath }

    init {
        // Kept on disk so the output can be compiled against React Native and Compose.
        val output = File("build/test-output")
        output.deleteRecursively()
        files.values.forEach {
            File(output, "${it.destination.name}/${it.relativePath}").apply { parentFile.mkdirs() }
                .writeText(it.content)
        }
    }

    private fun content(destination: FileDestination, path: String) = files.getValue(destination to path).content

    @Test
    fun `generates the library, module, views and hosts`() {
        val module = "android/src/main/java/me/nathanfallet/reactnativekmp"
        assertEquals(
            setOf(
                FileDestination.REACT_NATIVE_PACKAGE to "android/build.gradle.kts",
                FileDestination.REACT_NATIVE_PACKAGE to "android/src/main/AndroidManifest.xml",
                FileDestination.REACT_NATIVE_PACKAGE to "$module/NativeKmpModule.kt",
                FileDestination.REACT_NATIVE_PACKAGE to "$module/Rn2KmpConversions.kt",
                FileDestination.REACT_NATIVE_PACKAGE to "$module/NativeKmpPackage.kt",
                FileDestination.REACT_NATIVE_PACKAGE to "$module/GreetingViewManager.kt",
                FileDestination.KMP_ANDROID_MAIN to "sample/GreetingViewHost.kt",
                FileDestination.KMP_ANDROID_MAIN to "dev/rn2kmp/generated/Rn2KmpRuntime.kt",
            ),
            files.keys,
        )
    }

    @Test
    fun `links the KMP artifact from the configuration`() {
        val build = content(FileDestination.REACT_NATIVE_PACKAGE, "android/build.gradle.kts")
        assertContains(build, "implementation(\"me.nathanfallet.kmp:shared:1.0.0\")")
        assertContains(
            build,
            "commandLine(rn2kmpGradlew, \":shared:publishAllPublicationsToReactNativeKmpRepository\", \":shared:exportAndroidArtifacts\")"
        )
        assertContains(build, "libraryName = \"ReactNativeKmpSpec\"")
    }

    @Test
    fun `calls Kotlin from the module`() {
        val module = content(
            FileDestination.REACT_NATIVE_PACKAGE,
            "android/src/main/java/me/nathanfallet/reactnativekmp/NativeKmpModule.kt"
        )
        assertContains(module, "override fun sayHello(to: String?): String? {")
        assertContains(module, "sample.sayHello(to = (to as kotlin.String))")
        assertContains(module, "override fun fetchUser(id: Double, fallback: ReadableMap?, promise: Promise): Unit {")
        assertContains(module, "import sample.shout as rn2kmpExtension0")
        assertContains(module, "emitOnWithCallbacksOnValue(")
    }
}
