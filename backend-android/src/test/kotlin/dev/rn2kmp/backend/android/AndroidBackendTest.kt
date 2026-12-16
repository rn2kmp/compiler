package dev.rn2kmp.backend.android

import dev.rn2kmp.ir.backends.BackendConfiguration
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.callables.Flow
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration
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
            kmpProjectDirectory = "../../../..",
        ),
        kmpArtifact = "me.nathanfallet.kmp:shared:1.0.0",
        kmpRootDirectory = "../../../../..",
        kmpProjectPath = ":shared",
        mavenRepositoryDirectory = "../maven",
        publishTasks = listOf("publishAllPublicationsToRn2kmpRepository", "exportAndroidArtifacts"),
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
            "commandLine(rn2kmpGradlew, \":shared:publishAllPublicationsToRn2kmpRepository\", \":shared:exportAndroidArtifacts\")"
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

    @Test
    fun `observes top-level properties and member functions and cancels native collections`() {
        val reset = registry.functions.single { it.callable.exportedName == "reset" }.callable
        val counter = registry.types.filterIsInstance<TypeDeclaration.ReferenceType>()
            .single { it.exportedName == "Counter" }
        val load = counter.methods.single { it.exportedName == "load" }
        val flows = listOf(
            Flow(
                reset.copy(
                    identity = reset.identity.copy(
                        id = "flow:sample.count",
                        kotlinName = "currentCount",
                        qualifiedName = "sample.currentCount",
                    ),
                    exportedName = "currentCount",
                    returnType = Type.Primitive(PrimitiveKind.INT),
                ),
                isProperty = true,
            ),
            Flow(
                load.copy(
                    identity = load.identity.copy(
                        id = "flow:sample.Counter.user",
                        kotlinName = "userFlow",
                        qualifiedName = "sample.Counter.userFlow",
                    ),
                    exportedName = "userFlow",
                    isSuspend = false,
                ),
                isProperty = false,
            ),
        )

        val generated = AndroidBackend().generate(registry.copy(flows = flows), configuration)
        val module = generated.single { it.relativePath.endsWith("/NativeKmpModule.kt") }.content

        assertContains(module, "flowSubscriptions.observe(subscriptionId!!, null, sample.currentCount)")
        assertContains(module, "flowSubscriptions.observe(subscriptionId!!, instance, ")
        assertContains(module, "Rn2KmpHandles.get(instance!!)")
        assertContains(module, ".userFlow(id = (value0 as kotlin.String))")
        assertContains(module, "rn2kmpToWritable(mapOf(\"callbackId\" to subscriptionId!!, \"value\" to ")
        assertContains(module, "flowSubscriptions.stop(subscriptionId!!)")
        assertContains(module, "flowSubscriptions.release(handle!!)")
        assertContains(module, "flowSubscriptions.invalidate()")
        assertContains(
            generated.single { it.relativePath.endsWith("/Rn2KmpRuntime.kt") }.content,
            "class Rn2KmpFlowSubscriptions",
        )
    }

}
