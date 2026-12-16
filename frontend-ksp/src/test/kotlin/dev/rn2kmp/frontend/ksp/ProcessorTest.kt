package dev.rn2kmp.frontend.ksp

import com.google.devtools.ksp.impl.KotlinSymbolProcessing
import com.google.devtools.ksp.impl.KotlinSymbolProcessing.ExitCode
import com.google.devtools.ksp.processing.*
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSNode
import dev.rn2kmp.annotations.ReactNativeFunction
import dev.rn2kmp.ir.callables.CallableOwner
import dev.rn2kmp.ir.components.ComponentParameterBinding
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.*
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.util.*
import kotlin.test.*

class ProcessorTest {
    @Test
    fun `preserves callables ownership and dependency shapes`() {
        withProject(
            mapOf(
                "Api.kt" to api(
                    """
                class Bound
                data class Address(val city: String, val user: User?)
                data class User(@ReactNativeProperty("fullName") val name: String, val address: Address?)
                typealias Items<T> = List<T?>?
                @ReactNativeType("coordinates") class Point(val x: Int, val y: Double)
                @ReactNativeType class Box<T>(val item: T)
                @ReactNativeClass data class ByReference(val x: Int)
                @ReactNativeType enum class Mode { FIRST, SECOND }
                @ReactNativeClass class Counter(val initial: Int = 0) {
                    @ReactNativeFunction("fromName") constructor(name: String) : this(name.length)
                    @ReactNativeFunction fun String.display(): String = this
                    @ReactNativeProperty var count: Int = initial
                        private set
                    fun helper() = 0
                    companion object Factory {
                        @ReactNativeFunction fun make() = Counter()
                    }
                }
                object Tools {
                    @ReactNativeFunction fun measure(vararg values: Long): Long = values.sum()
                    fun hidden() = 0
                }
                @ReactNativeClass object Flags {
                    @ReactNativeProperty var enabled = true
                }
                @ReactNativeFunction("lookup")
                suspend fun User?.query(limit: Int = 2): Items<User> = null
                @ReactNativeFunction("readFloat") fun read(x: Float): Double = x.toDouble()
                @ReactNativeFunction("readInt") fun read(x: Int): Double = x.toDouble()
                @ReactNativeFunction fun <T : Bound> generic(value: T, callback: suspend T.(Int) -> T?): T = value
                @ReactNativeFunction fun points(): Array<Point> = emptyArray()
                @ReactNativeFunction fun box(value: Box<List<Int?>>): Box<List<Int?>> = value
                @ReactNativeFunction fun fail(): Nothing = error("failure")
                @ReactNativeProperty val flags: Flags = Flags
                fun hidden() = Unit
            """
                ),
                "Other.kt" to """
                package other
                import dev.rn2kmp.annotations.ReactNativeFunction as Export
                typealias ExportAlias = Export
                @ExportAlias("readOther") fun read(x: Int): Double = x.toDouble()
            """,
            )
        ) {
            val result = run()
            val registry = result.read()
            val functions = registry.functions.associateBy { it.callable.exportedName }.mapValues { it.value.callable }
            assertEquals(
                setOf("lookup", "readFloat", "readInt", "readOther", "generic", "points", "box", "fail"),
                functions.keys
            )
            assertEquals(8, functions.values.map { it.identity.id }.toSet().size)
            assertEquals("other.read", functions.getValue("readOther").identity.qualifiedName)
            assertEquals("Other", functions.getValue("readOther").sourceFileName)
            assertEquals("Api", functions.getValue("lookup").sourceFileName)
            val lookup = functions.getValue("lookup")
            val user = Type.Declared("type:sample.User")
            assertEquals(Type.Nullable(user), lookup.extensionReceiver)
            assertEquals(
                Type.Nullable(Type.Collection(CollectionKind.LIST, listOf(Type.Nullable(user)))),
                lookup.returnType
            )
            assertEquals(CallableOwner.TopLevel, lookup.owner)
            assertTrue(lookup.isSuspend)
            assertTrue(lookup.parameters.single().hasDefaultValue)
            assertEquals(Type.Nothing, functions.getValue("fail").returnType)

            val generic = functions.getValue("generic")
            val parameter = generic.typeParameters.single()
            val variable = Type.TypeParameter(parameter.id)
            assertEquals(listOf(Type.Declared("type:sample.Bound")), parameter.upperBounds)
            assertEquals(variable, generic.returnType)
            assertEquals(
                Type.Function(
                    variable,
                    listOf(Type.Primitive(PrimitiveKind.INT)),
                    Type.Nullable(variable),
                    true,
                    false
                ),
                generic.parameters[1].type,
            )

            val types = registry.types.associateBy { it.identity.kotlinName }
            val userType = assertIs<TypeDeclaration.ValueType>(types["User"])
            val address = assertIs<TypeDeclaration.ValueType>(types["Address"])
            val box = assertIs<TypeDeclaration.ValueType>(types["Box"])
            assertEquals(Type.TypeParameter(box.typeParameters.single().id), box.fields.single().type)
            assertEquals(
                Type.Declared(
                    box.identity.id, listOf(
                        Type.Collection(
                            CollectionKind.LIST, listOf(Type.Nullable(Type.Primitive(PrimitiveKind.INT))),
                        )
                    )
                ),
                functions.getValue("box").returnType,
            )
            assertEquals(
                KotlinTypeKind.DATA_CLASS,
                assertIs<TypeDeclaration.ReferenceType>(types["ByReference"]).kotlinKind
            )
            assertFalse(userType.isExported)
            assertFalse(address.isExported)
            assertTrue(userType.methods.isEmpty())
            assertEquals(listOf("fullName", "address"), userType.fields.map { it.exportedName })
            assertEquals(
                listOf(FieldBinding("name", "name"), FieldBinding("address", "address")),
                userType.construction.fieldBindings
            )
            assertEquals(Type.Nullable(user), address.fields.last().type)
            assertTrue(assertIs<TypeDeclaration.ValueType>(types["Point"]).isExported)
            assertEquals(
                listOf("FIRST", "SECOND"),
                assertIs<TypeDeclaration.EnumType>(types["Mode"]).entries.map { it.kotlinName })

            val counter = assertIs<TypeDeclaration.ReferenceType>(types["Counter"])
            assertTrue(counter.isExported)
            assertEquals(setOf(null, "fromName"), counter.constructors.map { it.exportedName }.toSet())
            assertTrue(counter.constructors.single { it.isPrimary }.parameters.single().hasDefaultValue)
            assertEquals("type:sample.Counter.Factory", counter.companionId)
            val memberExtension = counter.methods.single()
            assertEquals(CallableOwner.Instance(counter.identity.id), memberExtension.owner)
            assertEquals(Type.Primitive(PrimitiveKind.STRING), memberExtension.extensionReceiver)
            val count = counter.properties.single()
            assertTrue(count.isMutable)
            assertTrue(count.hasGetter)
            assertFalse(count.hasSetter)

            val factory = assertIs<TypeDeclaration.SingletonType>(types["Factory"])
            assertEquals(CallableOwner.Companion(factory.identity.id), factory.methods.single().owner)
            val tools = assertIs<TypeDeclaration.SingletonType>(types["Tools"])
            assertFalse(tools.isExported)
            assertEquals(CallableOwner.Object(tools.identity.id), tools.methods.single().owner)
            assertEquals(Type.Primitive(PrimitiveKind.LONG), tools.methods.single().parameters.single().type)
            assertTrue(tools.methods.single().parameters.single().isVararg)
            assertTrue(assertIs<TypeDeclaration.SingletonType>(types["Flags"]).properties.single().hasSetter)
            assertEquals("flags", registry.properties.single().exportedName)
            assertEquals(registry, Json.decodeFromString<Registry>(Json.encodeToString(registry)))
        }
    }

    @Test
    fun `preserves component signature and binding order`() = withProject(
        mapOf(
            "Compose.kt" to """
            package androidx.compose.runtime
            @Target(AnnotationTarget.FUNCTION, AnnotationTarget.TYPE)
            annotation class Composable
        """,
            "Modifier.kt" to """
            package androidx.compose.ui
            interface Modifier { companion object : Modifier }
        """,
            "Screen.kt" to api(
                """
            import androidx.compose.runtime.Composable
            import androidx.compose.ui.Modifier
            data class Title(val text: String)
            @ReactNativeComponent("Profile")
            @Composable
            fun Screen(
                title: Title?,
                onTap: ((count: Int) -> Unit)? = null,
                modifier: Modifier = Modifier,
                content: @Composable () -> Unit = {},
                formatter: (Long) -> String,
            ) {}
        """
            ),
        )
    ) {
        val registry = run().read()
        val component = registry.components.single()
        assertEquals("Profile", component.callable.exportedName)
        assertEquals(listOf("title", "formatter"), component.props.map { it.exportedName })
        assertEquals(listOf("onTap"), component.events.map { it.exportedName })
        assertEquals(
            listOf("title", "onTap", "modifier", "content", "formatter"),
            component.parameterBindings.map { it.parameterName })
        assertEquals(
            listOf("modifier", "content"),
            component.parameterBindings.filterIsInstance<ComponentParameterBinding.UseDefault>()
                .map { it.parameterName })
        assertTrue(assertIs<Type.Function>(component.callable.parameters[3].type).isComposable)
        val onTap = assertIs<Type.Function>(assertIs<Type.Nullable>(component.callable.parameters[1].type).inner)
        assertEquals(listOf<String?>("count"), onTap.parameterNames)
        assertEquals(
            listOf<String?>(null),
            assertIs<Type.Function>(component.callable.parameters[4].type).parameterNames
        )
        assertEquals("Screen", component.callable.sourceFileName)
    }

    @Test
    fun `models StateFlow properties and functions with all parameters`() = withProject(
        mapOf("Streams.kt" to api("""
            import kotlinx.coroutines.flow.StateFlow
            import kotlinx.coroutines.flow.MutableStateFlow

            data class Item(val id: Int)

            @ReactNativeFlow val count: StateFlow<Int> = MutableStateFlow(0)
            @ReactNativeFlow fun idle(): StateFlow<Int> = count
            @ReactNativeClass class Screen {
                @ReactNativeFlow val state: StateFlow<Int> get() = count
                @ReactNativeFlow("screenItem")
                fun item(id: Int, locale: String, preview: Boolean): StateFlow<Item?> = MutableStateFlow(null)
            }
        """)),
    ) {
        val flows = run().read().flows.associateBy { it.callable.exportedName }
        assertEquals(setOf("count", "idle", "screenItem", "screenState"), flows.keys)
        assertTrue(flows.getValue("count").isProperty)
        assertTrue(flows.getValue("idle").callable.parameters.isEmpty())
        val member = flows.getValue("screenItem").callable
        assertIs<CallableOwner.Instance>(member.owner)
        assertIs<Type.Nullable>(member.returnType)
        assertEquals(listOf("id", "locale", "preview"), member.parameters.map { it.kotlinName })
    }

    @Test
    fun `diagnoses non StateFlow declarations`() = withProject(
        mapOf("Streams.kt" to api("""
            import kotlinx.coroutines.flow.Flow
            import kotlinx.coroutines.flow.StateFlow
            import kotlinx.coroutines.flow.MutableStateFlow

            @ReactNativeFlow fun invalidFlow(): Flow<Int> = MutableStateFlow(0)
        """)),
    ) {
        val result = run()
        assertTrue(result.errors.any { "StateFlow<T>" in it })
    }

    @Test
    fun `diagnoses invalid exposures without writing a registry`() = withProject(
        mapOf(
            "Invalid.kt" to api(
                """
            @ReactNativeFunction private fun hidden() {}
            @ReactNativeFunction("invalid name") fun badName() {}
            @ReactNativeFunction fun star(value: List<*>) {}
            @ReactNativeClass @ReactNativeType class Conflicted
            @ReactNativeType class NoField(x: String)
            @ReactNativeComponent fun missingCompose() {}
            @ReactNativeProperty fun wrongTarget() {}
        """
            ),
        )
    ) {
        val result = run()
        assertEquals(ExitCode.PROCESSING_ERROR, result.exit)
        assertNull(result.json)
        listOf(
            "must be public", "not a valid exported identifier", "star projection", "only one RN2KMP",
            "without a matching public property", "requires androidx.compose.runtime.Composable",
            "ReactNativeProperty requires a property"
        ).forEach {
            assertTrue(result.errors.any { message -> it in message }, result.errors.toString())
        }
    }

    @Test
    fun `diagnoses public collisions for Kotlin overloads`() = withProject(
        mapOf(
            "Overloads.kt" to api(
                """
            @ReactNativeFunction fun overloaded(x: String) {}
            @ReactNativeFunction fun overloaded(x: Long) {}
        """
            ),
        )
    ) {
        val result = run()
        assertEquals(ExitCode.PROCESSING_ERROR, result.exit)
        assertNull(result.json)
        assertTrue(result.errors.any { "Exported name 'overloaded' conflicts" in it }, result.errors.toString())
    }

    @Test
    fun `includes old deferred and generated roots and produces deterministic bytes`() {
        val sources = mapOf(
            "Api.kt" to api(
                """
            @ReactNativeFunction fun early(): Int = 42
            @ReactNativeFunction fun later(): List<Generated?> = emptyList()
        """
            )
        )
        val first = withProject(sources) { run(listOf(generator)).also { it.read() } }
        val second = withProject(sources) { run(listOf(generator)).also { it.read() } }
        assertEquals(first.json, second.json)
        val registry = first.read()
        assertEquals(setOf("early", "later", "generated"), registry.functions.map { it.callable.exportedName }.toSet())
        assertEquals(listOf("Generated"), registry.types.map { it.identity.kotlinName })
    }

    @Test
    fun `fails on unresolved dependencies after the last round`() = withProject(
        mapOf(
            "Missing.kt" to api(
                """
            data class Record(val detail: Missing)
            @ReactNativeFunction fun record(): Record = error("missing")
        """
            ),
        )
    ) {
        val result = run()
        assertEquals(ExitCode.PROCESSING_ERROR, result.exit, result.errors.toString())
        assertNull(result.json)
        assertTrue(
            result.errors.any { "Cannot resolve Kotlin type" in it && "Missing" in it },
            result.errors.toString()
        )
    }

    @Test
    fun `incrementally updates changed dependencies and removes deleted exports`() = withProject(
        mapOf(
            "Data.kt" to api("data class Data(val count: Int)"),
            "Reader.kt" to api("@ReactNativeFunction fun read(): Data = error(\"unused\")"),
            "Deleted.kt" to api("@ReactNativeFunction fun deleted() {}"),
        )
    ) {
        val before = run(incrementalRun = true).read()
        assertEquals(2, before.functions.size)
        val data = File(src, "Data.kt")
        data.writeText(api("data class Data(val count: Long)"))
        val removed = File(src, "Deleted.kt")
        assertTrue(removed.delete())
        val after = run(incrementalRun = true, modified = listOf(data), removed = listOf(removed)).read()
        assertEquals(listOf("read"), after.functions.map { it.callable.exportedName })
        assertEquals(
            Type.Primitive(PrimitiveKind.LONG),
            assertIs<TypeDeclaration.ValueType>(after.types.single()).fields.single().type
        )
    }

    private val generator = SymbolProcessorProvider { environment ->
        object : SymbolProcessor {
            private var generated = false

            override fun process(resolver: Resolver): List<KSAnnotated> {
                if (!generated) {
                    generated = true
                    environment.codeGenerator.createNewFile(Dependencies.ALL_FILES, "sample", "Generated")
                        .bufferedWriter().use {
                            it.write(
                                api(
                                    """
                                data class Generated(val value: Int)
                                @ReactNativeFunction fun generated(): Generated = Generated(42)
                            """
                                )
                            )
                        }
                }
                return emptyList()
            }
        }
    }

    private fun api(body: String) = "package sample\nimport dev.rn2kmp.annotations.*\n" + body.trimIndent()

    private fun <T> withProject(sources: Map<String, String>, test: Project.() -> T): T {
        val base = Files.createTempDirectory("rn2kmp-ksp-test").toFile()
        try {
            val project = Project(base)
            sources.forEach { (name, source) -> File(project.src, name).writeText(source.trimIndent()) }
            return project.test()
        } finally {
            base.deleteRecursively()
        }
    }

    private class Project(private val base: File) {
        val src = File(base, "src").apply { mkdirs() }

        fun run(
            extra: List<SymbolProcessorProvider> = emptyList(),
            incrementalRun: Boolean = false,
            modified: List<File> = emptyList(),
            removed: List<File> = emptyList(),
        ): Result {
            val config = KSPJvmConfig.Builder().apply {
                moduleName = "frontend-test"
                incremental = incrementalRun
                modifiedSources = modified
                removedSources = removed
                sourceRoots = listOf(src)
                libraries = listOf(Unit::class.java, ReactNativeFunction::class.java, kotlinx.coroutines.flow.StateFlow::class.java).map {
                    File(it.protectionDomain.codeSource.location.toURI())
                }
                projectBaseDir = base
                outputBaseDir = File(base, "out")
                cachesDir = File(base, "cache")
                classOutputDir = File(outputBaseDir, "classes")
                kotlinOutputDir = File(outputBaseDir, "kotlin")
                javaOutputDir = File(outputBaseDir, "java")
                resourceOutputDir = File(outputBaseDir, "resources")
                jdkHome = File(System.getProperty("java.home"))
                jvmTarget = "21"
                languageVersion = "2.3"
                apiVersion = "2.3"
            }.build()
            val logger = TestLogger()
            val provider = ServiceLoader.load(SymbolProcessorProvider::class.java)
                .single { it is Rn2KmpProcessorProvider }
            val exit = KotlinSymbolProcessing(config, listOf(provider) + extra, logger).execute()
            val output = File(config.resourceOutputDir, "rn2kmp/registry.json")
            return Result(exit, output.takeIf { it.isFile }?.readText(), logger.errors)
        }
    }

    private data class Result(val exit: ExitCode, val json: String?, val errors: List<String>) {
        fun read(): Registry {
            assertEquals(ExitCode.OK, exit, errors.joinToString("\n"))
            return Json.decodeFromString(assertNotNull(json))
        }
    }

    private class TestLogger : KSPLogger {
        val errors = mutableListOf<String>()
        override fun logging(message: String, symbol: KSNode?) = Unit
        override fun info(message: String, symbol: KSNode?) = Unit
        override fun warn(message: String, symbol: KSNode?) = Unit
        override fun error(message: String, symbol: KSNode?) {
            errors += message
        }

        override fun exception(e: Throwable) {
            errors += e.stackTraceToString()
        }
    }
}
