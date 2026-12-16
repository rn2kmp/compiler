package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.backends.BackendConfiguration
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.callables.Flow
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class IosBackendTest {
    private val registry = Json.decodeFromString<Registry>(
        javaClass.getResource("/sample-registry.json")!!.readText()
    )

    private val configuration = IosBackendConfiguration(
        common = BackendConfiguration(
            packageName = "react-native-kmp",
            packageVersion = "1.0.0",
            moduleName = "NativeKmp",
            codegenName = "ReactNativeKmpSpec",
            androidNamespace = "me.nathanfallet.reactnativekmp",
            sharedPackageName = "react-native-kmp-shared",
            kmpProjectDirectory = "../../../..",
        ),
        frameworkName = "Shared",
        podName = "shared",
    )

    private val files = IosBackend().generate(registry, configuration).associateBy { it.destination to it.relativePath }

    init {
        // Kept on disk so the output can be compiled against the Kotlin/Native framework and React Native.
        val output = File("build/test-output")
        output.deleteRecursively()
        files.values.forEach {
            File(output, "${it.destination.name}/${it.relativePath}").apply { parentFile.mkdirs() }
                .writeText(it.content)
        }
    }

    private fun content(destination: FileDestination, path: String) = files.getValue(destination to path).content

    @Test
    fun `generates the pod, module, views and hosts`() {
        assertEquals(
            setOf(
                FileDestination.REACT_NATIVE_PACKAGE to "react-native-kmp.podspec",
                FileDestination.REACT_NATIVE_PACKAGE to "ios/Rn2KmpConversions.h",
                FileDestination.REACT_NATIVE_PACKAGE to "ios/RCTNativeKmp.h",
                FileDestination.REACT_NATIVE_PACKAGE to "ios/RCTNativeKmp.mm",
                FileDestination.REACT_NATIVE_PACKAGE to "ios/RCTGreetingViewView.h",
                FileDestination.REACT_NATIVE_PACKAGE to "ios/RCTGreetingViewView.mm",
                FileDestination.KMP_IOS_MAIN to "sample/GreetingViewHost.kt",
                FileDestination.KMP_IOS_MAIN to "dev/rn2kmp/generated/Rn2KmpRuntime.kt",
                FileDestination.KMP_PROJECT to "package.json",
            ),
            files.keys,
        )
    }

    @Test
    fun `calls the Kotlin Objective-C export`() {
        val module = content(FileDestination.REACT_NATIVE_PACKAGE, "ios/RCTNativeKmp.mm")
        assertContains(module, "- (NSString *)sayHello:(NSString *)arg0")
        assertContains(module, "[SharedGreeting_utilKt sayHelloTo:((NSString *)js0)]")
        assertContains(module, "completionHandler:^(SharedUser * _Nullable result, NSError * _Nullable error)")
        assertContains(module, "[SharedGreeting_utilKt shout:((NSString *)js0) times:[(NSNumber *)js1 intValue]]")
        assertContains(module, "[SharedCounterCompanion.shared make]")
        assertContains(module, "[SharedRn2KmpHandles.shared removeHandle:(NSString *)js0]")
    }

    @Test
    fun `observes top-level and member state and tears down subscriptions`() {
        val fetchUser = registry.functions.first().callable
        val increment = registry.types.filterIsInstance<TypeDeclaration.ReferenceType>()
            .single { it.exportedName == "Counter" }.methods.single { it.exportedName == "increment" }
        val currentUser = fetchUser.copy(
            identity = fetchUser.identity.copy(
                id = "currentUser",
                kotlinName = "currentUser",
                qualifiedName = "sample.currentUser",
            ),
            exportedName = "currentUser",
            parameters = emptyList(),
            returnType = Type.Nullable(fetchUser.returnType),
            isSuspend = false,
        )
        val countBy = increment.copy(
            identity = increment.identity.copy(
                id = "countBy",
                kotlinName = "countBy",
                qualifiedName = "sample.Counter.countBy",
            ),
            exportedName = "countBy",
        )
        val files = IosBackend().generate(
            registry.copy(flows = listOf(Flow(currentUser, isProperty = true), Flow(countBy, isProperty = false))),
            configuration,
        )
        val module = files.single { it.relativePath == "ios/RCTNativeKmp.mm" }.content
        val runtime = files.single { it.relativePath.endsWith("Rn2KmpRuntime.kt") }.content

        assertContains(runtime, "class Rn2KmpFlowSubscriptions")
        assertContains(module, "SharedRn2KmpFlowSubscriptions *_flowSubscriptions;")
        assertContains(module, "ownerHandle:nil flow:[SharedGreeting_utilKt currentUser]")
        assertContains(module, "emitOnRn2kmpObserveCurrentUser:@{@\"callbackId\": js0, @\"value\": rn2kmpOrNull(")
        assertContains(module, "ownerHandle:(NSString *)js1 flow:[")
        assertContains(module, "countByBy:[(NSNumber *)js2 intValue]]")
        assertContains(module, "[_flowSubscriptions stopId:(NSString *)js0];")
        assertContains(module, "[_flowSubscriptions releaseOwnerHandle:(NSString *)js0];")
        assertContains(module, "[_flowSubscriptions invalidate];")
    }

    @Test
    fun `prefixes Objective-C names as Kotlin Native does`() {
        // Checked against the headers Kotlin/Native generates for these framework names.
        assertEquals("Shared", objcPrefix("Shared"))
        assertEquals("Shared", objcPrefix("shared"))
        assertEquals("MyKit", objcPrefix("MyKit"))
        assertEquals("RNK", objcPrefix("ReactNativeKmp"))
    }

    @Test
    fun `imports the framework by its name and uses its prefix`() {
        // The default framework of the Kotlin CocoaPods plugin is named after the project, in lower case.
        val files = IosBackend().generate(registry, configuration.copy(frameworkName = "shared"))
        val module = files.single { it.relativePath == "ios/RCTNativeKmp.mm" }.content
        val conversions = files.single { it.relativePath == "ios/Rn2KmpConversions.h" }.content
        val view = files.single { it.relativePath == "ios/RCTGreetingViewView.mm" }.content
        assertContains(conversions, "#import <shared/shared.h>")
        assertContains(view, "#import <shared/shared.h>")
        assertContains(module, "[SharedGreeting_utilKt sayHelloTo:((NSString *)js0)]")
    }

    @Test
    fun `depends on the KMP pod`() {
        assertContains(
            content(FileDestination.REACT_NATIVE_PACKAGE, "react-native-kmp.podspec"),
            "s.dependency \"shared\""
        )
        assertContains(content(FileDestination.KMP_PROJECT, "package.json"), "\"name\": \"react-native-kmp-shared\"")
    }
}
