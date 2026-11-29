package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.BackendConfiguration
import dev.rn2kmp.ir.registry.Registry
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
                "package.json",
                ".gitignore",
            ),
            files.keys,
        )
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
    fun `configures codegen from the configuration`() {
        val packageJson = files.getValue("package.json").content
        assertContains(packageJson, "\"javaPackageName\": \"me.nathanfallet.reactnativekmp\"")
        assertContains(packageJson, "\"NativeKmp\": \"RCTNativeKmp\"")
        assertContains(packageJson, "\"className\": \"RCTGreetingViewView\"")
        assertContains(packageJson, "\"react-native-kmp-shared\": \"file:../../../..\"")
    }
}
