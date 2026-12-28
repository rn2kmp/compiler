package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.BackendConfiguration
import dev.rn2kmp.ir.callables.Flow
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.Type
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class TypeScriptBackendTest {
    private val registry = Json.decodeFromString<Registry>(
        javaClass.getResource("/sample-registry.json")!!.readText()
    )

    private val configuration = TypeScriptBackendConfiguration(
        common = BackendConfiguration(
            packageName = "react-native-kmp",
            packageVersion = "1.0.0",
            moduleName = "NativeKmp",
            codegenName = "ReactNativeKmpSpec",
            androidNamespace = "me.nathanfallet.reactnativekmp",
            sharedPackageName = "react-native-kmp-shared",
            kmpProjectDirectory = "../../../..",
        ),
    )

    private val files = TypeScriptBackend().generate(registry, configuration).associateBy { it.relativePath }

    init {
        // Kept on disk so the output can be checked with the React Native codegen and tsc.
        val output = File("build/test-output/package")
        output.deleteRecursively()
        files.values.forEach { File(output, it.relativePath).apply { parentFile.mkdirs() }.writeText(it.content) }
    }

    @Test
    fun `generates every package file`() {
        assertEquals(
            setOf(
                "src/NativeKmp.ts",
                "src/GreetingViewNativeComponent.ts",
                "src/types.ts",
                "src/index.ts",
                "server/NativeKmp.ts",
                "server/GreetingViewNativeComponent.ts",
                "server/types.ts",
                "server/index.ts",
                "package.json",
                ".gitignore",
            ),
            files.keys,
        )
    }

    @Test
    fun `exposes native bindings to Node without evaluating React Native codegen`() {
        val manifest = files.getValue("package.json").content
        assertContains(manifest, "\"node\": \"./server/index.ts\"")
        assertContains(manifest, "\"react-native\": \"./src/index.ts\"")
        val adapter = files.getValue("server/NativeKmp.ts").content
        assertContains(adapter, "sayHello: unavailable")
        assertContains(adapter, "onWithCallbacksOnValue: () => ({ remove() {} })")
        assertContains(files.getValue("server/GreetingViewNativeComponent.ts").content, "return null;")
        assertEquals(files.getValue("src/index.ts").content, files.getValue("server/index.ts").content)
    }

    @Test
    fun `declares the module spec with typed structs, handles, promises and emitters`() {
        val spec = files.getValue("src/NativeKmp.ts").content
        assertContains(spec, "export type Mode = 'FIRST' | 'SECOND_VALUE';")
        assertContains(spec, "sayHello(to: string): string;")
        assertContains(spec, "fetchUser(id: number, fallback: User | null): Promise<User>;")
        assertContains(spec, "ping(): Promise<void>;")
        assertContains(spec, "reset(): boolean;")
        assertContains(spec, "Counter_increment(instance: string, by: number): number;")
        assertContains(spec, "Counter_make(): string;")
        assertContains(spec, "readonly onWithCallbacksOnValue: CodegenTypes.EventEmitter<OnWithCallbacksOnValueEvent>;")
        assertContains(spec, "releaseHandle(handle: string): boolean;")
        assertContains(spec, "TurboModuleRegistry.getEnforcing<Spec>('NativeKmp')")
    }

    @Test
    fun `generates typed hooks with private native observation and cleanup`() {
        val template = registry.functions.first().callable
        val flows = listOf(
            Flow(template.copy(exportedName = "current", parameters = emptyList()), isProperty = true),
            Flow(template.copy(exportedName = "filtered", returnType = Type.Nullable(template.returnType)), isProperty = false),
        )
        val generated = TypeScriptBackend().generate(registry.copy(flows = flows), configuration)
            .associate { it.relativePath to it.content }
        val index = generated.getValue("src/index.ts")
        val spec = generated.getValue("src/NativeKmp.ts")
        assertContains(index, "function useCurrent(): ")
        assertContains(index, "function useFiltered(...args: [")
        assertContains(index, "const subscription = Native.onRn2kmpObserveFiltered")
        assertContains(index, "event.callbackId === subscriptionId")
        assertContains(index, "Native.rn2kmpStopFlow(subscriptionId)")
        assertContains(index, "Object.is(value, b[index])")
        assertContains(spec, "readonly onRn2kmpObserveFiltered: CodegenTypes.EventEmitter<")
    }

    @Test
    fun `declares components with fabric transports`() {
        val spec = files.getValue("src/GreetingViewNativeComponent.ts").content
        assertContains(spec, "count: CodegenTypes.Int32;")
        assertContains(spec, "mode?: CodegenTypes.WithDefault<'FIRST' | 'SECOND_VALUE', 'FIRST'>;")
        assertContains(spec, "user?: CodegenTypes.UnsafeMixed;")
        assertContains(spec, "counter?: CodegenTypes.WithDefault<string, null>;")
        assertContains(spec, "onTap?: CodegenTypes.DirectEventHandler<Readonly<{ count: CodegenTypes.Int32 }>>;")
        assertContains(spec, "onClose?: CodegenTypes.DirectEventHandler<null>;")
    }

    @Test
    fun `adds browser bindings without regenerating the native facade differently`() {
        val generated = TypeScriptBackend().generate(registry, configuration.copy(web = true))
            .associate { it.relativePath to it.content }
        files.filterKeys { it.startsWith("src/") }.forEach { (path, file) ->
            assertEquals(file.content, generated.getValue(path))
        }
        val manifest = generated.getValue("package.json")
        assertContains(manifest, """"browser": "./web/index.ts"""")
        assertContains(manifest, """"react-native": "./src/index.ts"""")
        assertContains(generated.getValue("web/NativeKmp.ts"), "Kotlin.rn2kmpCall('sayHello', [to])")
        assertContains(generated.getValue("web/index.ts"), "React.createElement(ComposeHost")
        assertContains(generated.getValue("dev/rn2kmp/generated/Rn2KmpWeb.kt"), "ComposeViewport(viewportContainer = viewport)")
    }

    @Test
    fun `dispatches flow observation and cleanup through Kotlin on the web`() {
        val template = registry.functions.first().callable
        val flows = listOf(Flow(template.copy(exportedName = "current", parameters = emptyList()), isProperty = true))
        val generated = TypeScriptBackend().generate(registry.copy(flows = flows), configuration.copy(web = true))
            .associate { it.relativePath to it.content }
        val browser = generated.getValue("web/index.ts")
        val kotlin = generated.getValue("dev/rn2kmp/generated/Rn2KmpWeb.kt")
        assertContains(browser, "useCurrent()")
        assertContains(browser, "Native.rn2kmpStopFlow(subscriptionId)")
        assertContains(kotlin, "flowSubscriptions.observe(")
        assertContains(kotlin, "flowSubscriptions.stop(")
        assertContains(kotlin, """rn2kmpEmit("onRn2kmpObserveCurrent", """)
    }

    @Test
    fun `uses the packaged resource reader only for browser components with resources`() {
        val generated = TypeScriptBackend().generate(registry, configuration.copy(web = true, webResources = true))
            .associate { it.relativePath to it.content }
        assertContains(generated.getValue("dev/rn2kmp/generated/Rn2KmpWeb.kt"), "WithRn2kmpResources {")
        val reader = generated.getValue("dev/rn2kmp/generated/Rn2KmpWebResources.kt")
        assertContains(reader, "LocalResourceReader provides reader")
        assertContains(reader, "rn2kmpResourceBytes(path)?.copyOf()")
    }

    @Test
    fun `configures codegen from the configuration`() {
        val packageJson = files.getValue("package.json").content
        assertContains(packageJson, "\"javaPackageName\": \"me.nathanfallet.reactnativekmp\"")
        assertContains(packageJson, "\"NativeKmp\": \"RCTNativeKmp\"")
        assertContains(packageJson, "\"className\": \"RCTGreetingViewView\"")
        assertContains(packageJson, "\"react-native-kmp-shared\": \"file:../../../..\"")
    }
}
