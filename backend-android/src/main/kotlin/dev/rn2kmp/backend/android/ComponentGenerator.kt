package dev.rn2kmp.backend.android

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.bindings.*
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/**
 * Generates, for each component, the Compose view host in the KMP Android source set and the
 * Fabric view manager in the React Native package.
 *
 * The host keeps Compose out of the React Native library, which only sees a `FrameLayout`.
 */
class ComponentGenerator : Backend<AndroidBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: AndroidBackendConfiguration,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val conversions = AndroidConversions(bindings)
        val directory = "android/src/main/java/${configuration.common.androidNamespace.replace('.', '/')}"
        return bindings.components.flatMap { component ->
            listOf(
                GeneratedFile(
                    relativePath = "${
                        component.callable.identity.packageName.replace(
                            '.',
                            '/'
                        )
                    }/${component.hostName()}.kt",
                    content = host(bindings, component),
                    destination = FileDestination.KMP_ANDROID_MAIN,
                ),
                GeneratedFile(
                    relativePath = "$directory/${component.name}Manager.kt",
                    content = manager(bindings, conversions, component, configuration),
                    destination = FileDestination.REACT_NATIVE_PACKAGE,
                ),
            )
        }
    }

    private fun host(bindings: Bindings, component: ComponentBinding): String {
        val kotlin = KotlinCode(bindings)
        val name = component.hostName()
        return buildString {
            appendLine(KOTLIN_HEADER)
            appendLine("@file:Suppress(\"UNCHECKED_CAST\")")
            appendLine()
            if (component.callable.identity.packageName.isNotEmpty()) {
                appendLine("package ${kotlin.qualified(component.callable.identity.packageName)}")
                appendLine()
            }
            appendLine("import android.content.Context")
            appendLine("import android.widget.FrameLayout")
            appendLine("import androidx.compose.runtime.mutableStateOf")
            appendLine("import androidx.compose.ui.platform.ComposeView")
            appendLine()
            appendLine("/** Hosts the `${component.callable.identity.qualifiedName}` composable in a React Native view. */")
            appendLine("class $name(context: Context) : FrameLayout(context) {")
            component.props.forEach {
                appendLine("    private val ${it.kotlinName}State = mutableStateOf<Any?>(${Runtime.UNSET})")
            }
            component.events.forEach {
                appendLine("    var ${it.kotlinName}: ${kotlin.type(it.function)} = ${noop(it)}")
            }
            appendLine()
            appendLine("    override fun onAttachedToWindow() {")
            appendLine("        super.onAttachedToWindow()")
            appendLine("        if (childCount != 0) return")
            appendLine()
            appendLine("        // Fabric can measure this host before it is attached to a window.")
            appendLine("        addView(")
            appendLine("            ComposeView(context).apply {")
            appendLine("                setContent {")
            append(KotlinCode(bindings).composableCall(component, "                    "))
            appendLine("                }")
            appendLine("            },")
            appendLine("            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),")
            appendLine("        )")
            appendLine()
            appendLine("        // Fabric may already have laid out the empty host with these bounds.")
            appendLine("        post {")
            appendLine("            if (isAttachedToWindow && width > 0 && height > 0) {")
            appendLine("                forceLayout()")
            appendLine("                measure(")
            appendLine("                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),")
            appendLine("                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),")
            appendLine("                )")
            appendLine("                layout(left, top, right, bottom)")
            appendLine("            }")
            appendLine("        }")
            appendLine("    }")
            component.props.forEach {
                appendLine()
                appendLine(
                    "    fun update${it.kotlinName.replaceFirstChar { c -> c.uppercase() }}(value: ${
                        kotlin.type(
                            it.type
                        )
                    }) {"
                )
                appendLine("        ${it.kotlinName}State.value = value")
                appendLine("    }")
            }
            appendLine("}")
        }
    }

    private fun manager(
        bindings: Bindings,
        conversions: AndroidConversions,
        component: ComponentBinding,
        configuration: AndroidBackendConfiguration,
    ): String {
        val kotlin = conversions.kotlin
        val host =
            kotlin.qualified(component.callable.identity.packageName.let { if (it.isEmpty()) component.hostName() else "$it.${component.hostName()}" })
        val manager = "${component.name}Manager"
        return buildString {
            appendLine(KOTLIN_HEADER)
            appendLine("@file:Suppress(\"UNCHECKED_CAST\")")
            appendLine()
            appendLine("package ${configuration.common.androidNamespace}")
            appendLine()
            appendLine("import com.facebook.react.bridge.Dynamic")
            appendLine("import com.facebook.react.bridge.WritableMap")
            appendLine("import com.facebook.react.module.annotations.ReactModule")
            appendLine("import com.facebook.react.uimanager.SimpleViewManager")
            appendLine("import com.facebook.react.uimanager.ThemedReactContext")
            appendLine("import com.facebook.react.uimanager.UIManagerHelper")
            appendLine("import com.facebook.react.uimanager.ViewManagerDelegate")
            appendLine("import com.facebook.react.uimanager.events.Event")
            appendLine("import com.facebook.react.viewmanagers.${component.name}ManagerDelegate")
            appendLine("import com.facebook.react.viewmanagers.${component.name}ManagerInterface")
            appendLine()
            appendLine("@ReactModule(name = $manager.NAME)")
            appendLine("class $manager : SimpleViewManager<$host>(), ${component.name}ManagerInterface<$host> {")
            appendLine("    private val delegate = ${component.name}ManagerDelegate(this)")
            appendLine()
            appendLine("    override fun getDelegate(): ViewManagerDelegate<$host> = delegate")
            appendLine()
            appendLine("    override fun getName(): String = NAME")
            appendLine()
            appendLine("    override fun createViewInstance(context: ThemedReactContext): $host = $host(context).also { view ->")
            component.events.forEach { event ->
                val parameters = event.function.parameters.mapIndexed { index, type -> "p$index: ${kotlin.type(type)}" }
                val payload = event.fields.mapIndexed { index, field ->
                    "${field.name.kotlinString()} to ${fieldToJs(bindings, conversions, field.type, "p$index")}"
                }
                val arrow = if (parameters.isEmpty()) "" else "${parameters.joinToString(", ")} ->"
                appendLine("        view.${kotlin.name(event.kotlinName)} = { $arrow")
                appendLine(
                    "            dispatch(context, view, ${
                        event.dispatchedName().kotlinString()
                    }, mapOf(${payload.joinToString(", ")}))"
                )
                appendLine("        }")
            }
            appendLine("    }")
            component.props.forEach { prop ->
                val transport = bindings.fabricTransport(prop.type)
                appendLine()
                appendLine(
                    "    override fun set${prop.name.replaceFirstChar { it.uppercase() }}(view: $host, value: ${
                        setterType(
                            transport
                        )
                    }) {"
                )
                appendLine(
                    "        view.update${prop.kotlinName.replaceFirstChar { it.uppercase() }}(${
                        propFromJs(
                            bindings,
                            conversions,
                            prop.type,
                            transport
                        )
                    })"
                )
                appendLine("    }")
            }
            if (component.events.isNotEmpty()) {
                appendLine()
                appendLine("    override fun getExportedCustomDirectEventTypeConstants(): MutableMap<String, Any> {")
                appendLine("        val constants = super.getExportedCustomDirectEventTypeConstants() ?: mutableMapOf()")
                component.events.forEach {
                    appendLine(
                        "        constants[${
                            it.dispatchedName().kotlinString()
                        }] = mapOf(\"registrationName\" to ${it.name.kotlinString()})"
                    )
                }
                appendLine("        return constants")
                appendLine("    }")
                appendLine()
                appendLine("    private fun dispatch(context: ThemedReactContext, view: $host, name: String, payload: Map<String, Any?>) {")
                appendLine("        val surfaceId = UIManagerHelper.getSurfaceId(context)")
                appendLine("        val data = rn2kmpToWritable(payload) as WritableMap")
                appendLine("        UIManagerHelper.getEventDispatcherForReactTag(context, view.id)")
                appendLine("            ?.dispatchEvent(Rn2KmpEvent(surfaceId, view.id, name, data))")
                appendLine("    }")
                appendLine()
                appendLine("    private class Rn2KmpEvent(")
                appendLine("        surfaceId: Int,")
                appendLine("        viewTag: Int,")
                appendLine("        private val name: String,")
                appendLine("        private val data: WritableMap,")
                appendLine("    ) : Event<Rn2KmpEvent>(surfaceId, viewTag) {")
                appendLine("        override fun getEventName(): String = name")
                appendLine()
                appendLine("        override fun getEventData(): WritableMap = data")
                appendLine("    }")
            }
            appendLine()
            appendLine("    companion object {")
            appendLine("        const val NAME = ${component.name.kotlinString()}")
            appendLine("    }")
            appendLine("}")
        }
    }

    private fun setterType(transport: FabricTransport) = when (transport) {
        FabricTransport.BOOLEAN -> "Boolean"
        FabricTransport.INT32 -> "Int"
        FabricTransport.FLOAT -> "Float"
        FabricTransport.DOUBLE -> "Double"
        FabricTransport.STRING, FabricTransport.ENUM, FabricTransport.HANDLE -> "String?"
        FabricTransport.MIXED -> "Dynamic"
    }

    /** Converts a Fabric prop value to the Kotlin parameter type. */
    private fun propFromJs(
        bindings: Bindings,
        conversions: AndroidConversions,
        type: Type,
        transport: FabricTransport,
    ): String {
        val shape = bindings.shape(type)
        return when (transport) {
            FabricTransport.BOOLEAN, FabricTransport.FLOAT -> "value"
            FabricTransport.INT32 -> when ((shape as Shape.Primitive).kind) {
                PrimitiveKind.BYTE -> "value.toByte()"
                PrimitiveKind.SHORT -> "value.toShort()"
                PrimitiveKind.UBYTE -> "value.toUByte()"
                PrimitiveKind.USHORT -> "value.toUShort()"
                else -> "value"
            }

            FabricTransport.DOUBLE -> when ((shape as Shape.Primitive).kind) {
                PrimitiveKind.LONG -> "value.toLong()"
                PrimitiveKind.UINT -> "value.toLong().toUInt()"
                PrimitiveKind.ULONG -> "value.toLong().toULong()"
                else -> "value"
            }

            FabricTransport.STRING -> if ((shape as Shape.Primitive).kind == PrimitiveKind.CHAR) {
                "value.orEmpty().firstOrNull() ?: '\\u0000'"
            } else {
                "value.orEmpty()"
            }

            FabricTransport.ENUM -> {
                val enum = (shape as Shape.Enum).declaration
                conversions.fromJs(type, "(value ?: ${enum.entries.first().exportedName.kotlinString()})")
            }

            FabricTransport.HANDLE -> handleFromJs(conversions.kotlin, shape)
            FabricTransport.MIXED -> conversions.fromJs(type, "rn2kmpFromDynamic(value)")
        }
    }

    /** Fabric handles use an empty string for null. */
    private fun handleFromJs(kotlin: KotlinCode, shape: Shape): String {
        val nullable = shape is Shape.Nullable
        val reference = (if (shape is Shape.Nullable) shape.inner else shape) as Shape.Reference
        val value = when (reference.declaration) {
            is TypeDeclaration.SingletonType -> kotlin.qualified(reference.declaration)
            else -> "(${Runtime.HANDLES}.get(it) as ${kotlin.type(reference.type)})"
        }
        return if (nullable) {
            "value?.takeIf { it.isNotEmpty() }?.let { $value }"
        } else {
            "value!!.let { $value }"
        }
    }

    /** Converts a Kotlin event argument to its Fabric payload form. */
    private fun fieldToJs(bindings: Bindings, conversions: AndroidConversions, type: Type, expression: String): String =
        when (bindings.fabricTransport(type)) {
            FabricTransport.HANDLE -> {
                val shape = bindings.shape(type)
                val reference = (if (shape is Shape.Nullable) shape.inner else shape) as Shape.Reference
                when {
                    reference.declaration is TypeDeclaration.SingletonType -> "\"\""
                    shape is Shape.Nullable -> "$expression?.let { ${Runtime.HANDLES}.add(it) } ?: \"\""
                    else -> "${Runtime.HANDLES}.add($expression)"
                }
            }

            else -> conversions.toJs(type, expression)
        }

    private fun noop(event: EventBinding): String =
        if (event.function.parameters.isEmpty()) "{}" else "{ ${event.function.parameters.joinToString(", ") { "_" }} -> }"
}

internal fun ComponentBinding.hostName() = "${name}Host"

/** Name of the dispatched native event: `onTap` becomes `topTap`. */
internal fun EventBinding.dispatchedName() = "top" + name.removePrefix("on")
