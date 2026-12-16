package dev.rn2kmp.ir.bindings

import dev.rn2kmp.ir.callables.Callable
import dev.rn2kmp.ir.callables.CallableOwner
import dev.rn2kmp.ir.callables.Constructor
import dev.rn2kmp.ir.callables.Flow
import dev.rn2kmp.ir.callables.Property
import dev.rn2kmp.ir.components.Component
import dev.rn2kmp.ir.components.ComponentParameterBinding
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.CollectionKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/**
 * Platform-neutral description of the bridge between JavaScript and Kotlin.
 *
 * Every backend derives its names from this model, so the TypeScript spec, the Android
 * module and the iOS module always agree on method, emitter, prop and event names.
 */
class Bindings private constructor(
    val registry: Registry,
    val module: ModuleBinding,
    val components: List<ComponentBinding>,
) {
    val types: Map<String, TypeDeclaration> = registry.types.associateBy { it.identity.id }

    fun declaration(id: String): TypeDeclaration =
        types[id] ?: throw BindingException("Unknown declaration '$id' in the registry")

    /** How a Kotlin type crosses the bridge. */
    fun shape(type: Type): Shape = when (type) {
        is Type.Primitive -> Shape.Primitive(type.kind)
        is Type.Nullable -> {
            val inner = shape(type.inner)
            if (inner is Shape.Nullable) inner else Shape.Nullable(inner, type.inner)
        }

        is Type.Collection -> when (type.kind) {
            CollectionKind.MAP, CollectionKind.MUTABLE_MAP -> {
                val key = type.arguments.getOrNull(0)
                if (key != Type.Primitive(dev.rn2kmp.ir.types.PrimitiveKind.STRING)) {
                    throw BindingException("Only maps with String keys can cross the bridge")
                }
                Shape.Dictionary(type.kind, type.arguments[1], shape(type.arguments[1]))
            }

            else -> Shape.Array(type.kind, type.arguments.single(), shape(type.arguments.single()))
        }

        is Type.Declared -> {
            if (type.arguments.isNotEmpty()) {
                val declaration = declaration(type.declarationId)
                if (declaration !is TypeDeclaration.ReferenceType) {
                    throw BindingException("Generic value type '${declaration.identity.qualifiedName}' cannot cross the bridge")
                }
            }
            when (val declaration = declaration(type.declarationId)) {
                is TypeDeclaration.ValueType -> {
                    if (declaration.typeParameters.isNotEmpty()) {
                        throw BindingException("Generic value type '${declaration.identity.qualifiedName}' cannot cross the bridge")
                    }
                    Shape.Value(declaration)
                }

                is TypeDeclaration.EnumType -> Shape.Enum(declaration)
                is TypeDeclaration.ReferenceType -> Shape.Reference(declaration, type)
                is TypeDeclaration.SingletonType -> Shape.Reference(declaration, type)
            }
        }

        is Type.Function -> throw BindingException("Function types can only be used as callback parameters")
        is Type.TypeParameter -> throw BindingException("Type parameters cannot cross the bridge")
        Type.Unit, Type.Nothing -> Shape.Void
    }

    companion object {
        fun from(registry: Registry): Bindings {
            val builder = BindingsBuilder(registry)
            // Components first, so the module also lists the types only components use.
            val components = builder.components()
            return Bindings(registry, builder.module(), components)
        }
    }
}

class BindingException(message: String) : IllegalArgumentException(message)

/** Bridge shape of a Kotlin type. */
sealed interface Shape {
    data class Primitive(val kind: dev.rn2kmp.ir.types.PrimitiveKind) : Shape
    data class Nullable(val inner: Shape, val innerType: Type) : Shape
    data class Array(val kind: CollectionKind, val elementType: Type, val element: Shape) : Shape
    data class Dictionary(val kind: CollectionKind, val valueType: Type, val value: Shape) : Shape
    data class Value(val declaration: TypeDeclaration.ValueType) : Shape
    data class Enum(val declaration: TypeDeclaration.EnumType) : Shape

    /** A Kotlin object kept on the native side and referenced from JavaScript by a string handle. */
    data class Reference(val declaration: TypeDeclaration, val type: Type.Declared) : Shape
    data object Void : Shape
}

data class ModuleBinding(
    val methods: List<ModuleMethod>,
    val emitters: List<CallbackEmitter>,
    /** Value types and enums reachable from the module signatures, dependencies first. */
    val valueTypes: List<TypeDeclaration.ValueType>,
    val enums: List<TypeDeclaration.EnumType>,
    /** Reference and singleton types reachable from the module, for the JavaScript wrappers. */
    val referenceTypes: List<TypeDeclaration>,
)

data class ModuleMethod(
    /** Name of the method in the TurboModule spec. */
    val name: String,
    val target: MethodTarget,
    val parameters: List<BridgeParameter>,
    val returnType: Type,
    val isAsync: Boolean,
)

sealed interface MethodTarget {
    /** Calls a function. [owner] is the declaration of an object, companion or instance owner. */
    data class Call(val callable: Callable, val owner: TypeDeclaration?) : MethodTarget

    data class Construct(val type: TypeDeclaration.ReferenceType, val constructor: Constructor) : MethodTarget
    data class Get(val property: Property, val owner: TypeDeclaration?) : MethodTarget
    data class Set(val property: Property, val owner: TypeDeclaration?) : MethodTarget

    data class ObserveFlow(val flow: Flow, val owner: TypeDeclaration?, val emitter: CallbackEmitter) : MethodTarget
    data object StopFlow : MethodTarget

    /** Releases a handle so its Kotlin object can be collected. */
    data object Release : MethodTarget
}

sealed interface BridgeParameter {
    /** Name of the parameter in the TurboModule spec. */
    val name: String

    /**
     * Instance a member is called on: a handle for reference types, the value itself for value and enum types.
     */
    data class Instance(override val name: String, val declaration: TypeDeclaration) : BridgeParameter

    /** Extension receiver of the callable. */
    data class Receiver(override val name: String, val type: Type) : BridgeParameter

    data class Value(override val name: String, val kotlinName: String, val type: Type, val isVararg: Boolean) :
        BridgeParameter

    /** A Kotlin lambda, passed as a callback ID string and invoked through [emitter]. */
    data class Callback(
        override val name: String,
        val kotlinName: String,
        val function: Type.Function,
        val isNullable: Boolean,
        val emitter: CallbackEmitter,
    ) : BridgeParameter

    /** Raw handle string, used by [MethodTarget.Release]. */
    data class Handle(override val name: String) : BridgeParameter
}

/**
 * TurboModule event emitter used to invoke JavaScript callbacks.
 * Its payload is `{ callbackId: string, ...fields }`.
 */
data class CallbackEmitter(
    val name: String,
    val fields: List<CallbackField>,
)

data class CallbackField(val name: String, val type: Type)

data class ComponentBinding(
    val component: Component,
    /** Native component name, used by codegen, view managers and Fabric views. */
    val name: String,
    val props: List<PropBinding>,
    val events: List<EventBinding>,
    /** Parameters left to their Kotlin default value. */
    val defaults: List<String>,
) {
    val callable: Callable get() = component.callable
}

data class PropBinding(val name: String, val kotlinName: String, val type: Type, val hasDefaultValue: Boolean)

data class EventBinding(
    val name: String,
    val kotlinName: String,
    val function: Type.Function,
    val isNullable: Boolean,
    val fields: List<CallbackField>,
)

private val reservedNames = setOf(
    // JavaScript
    "arguments", "await", "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete",
    "do", "else", "enum", "eval", "export", "extends", "false", "finally", "for", "function", "if", "implements",
    "import", "in", "instanceof", "interface", "let", "new", "null", "package", "private", "protected", "public",
    "return", "static", "super", "switch", "this", "throw", "true", "try", "typeof", "var", "void", "while", "with",
    "yield",
    // Java, used for the codegen Java spec parameters
    "abstract", "assert", "boolean", "byte", "char", "double", "final", "float", "goto", "int", "long", "native",
    "short", "strictfp", "synchronized", "throws", "transient", "volatile",
    // Generated code
    "promise", "resolve", "reject", "callbackId",
)

/** Name usable as a parameter in the TypeScript, Java and Objective-C code generated from the spec. */
fun safeName(name: String): String = if (name in reservedNames) "${name}_" else name

/** Payload field names of a lambda, from its declared names or positional fallbacks. */
fun Type.Function.fieldNames(): List<String> {
    val declared = parameterNames.takeIf { it.size == parameters.size } ?: parameters.map { null }
    if (parameters.size == 1) return listOf(declared.single() ?: "value")
    return declared.mapIndexed { index, name -> name ?: "arg$index" }
}

private class BindingsBuilder(private val registry: Registry) {
    private val types = registry.types.associateBy { it.identity.id }
    private val methods = mutableListOf<ModuleMethod>()
    private val emitters = mutableListOf<CallbackEmitter>()
    private val valueTypes = linkedMapOf<String, TypeDeclaration.ValueType>()
    private val enums = linkedMapOf<String, TypeDeclaration.EnumType>()
    private val referenceTypes = linkedMapOf<String, TypeDeclaration>()
    private val visiting = mutableSetOf<String>()
    private val companionOuters = registry.types.filterIsInstance<TypeDeclaration.ReferenceType>()
        .mapNotNull { outer -> outer.companionId?.let { it to outer } }.toMap()

    fun module(): ModuleBinding {
        registry.functions.forEach { function ->
            val callable = function.callable
            val owner = ownerDeclaration(callable.owner)
            // Members of exported types are added below with their owner.
            if (owner == null) addCall(callable, null)
        }
        registry.properties.filter { ownerDeclaration(it.owner) == null }.forEach { addProperty(it, null) }

        registry.types.filter { it.isExported }.forEach { declaration ->
            when (declaration) {
                is TypeDeclaration.ReferenceType -> addReferenceMembers(declaration)
                is TypeDeclaration.SingletonType -> addSingletonMembers(declaration)
                is TypeDeclaration.ValueType -> declaration.methods.forEach { addCall(it, declaration) }
                is TypeDeclaration.EnumType -> visitType(Type.Declared(declaration.identity.id))
            }
        }
        // Members annotated on unexported owners still belong to the module.
        registry.functions.map { it.callable }.filter { callable ->
            val owner = ownerDeclaration(callable.owner)
            owner != null && !owner.isExported && methods.none { (it.target as? MethodTarget.Call)?.callable == callable }
        }.forEach { addCall(it, ownerDeclaration(it.owner)) }
        registry.properties.filter { property ->
            val owner = ownerDeclaration(property.owner)
            owner != null && !owner.isExported && methods.none { (it.target as? MethodTarget.Get)?.property == property }
        }.forEach { addProperty(it, ownerDeclaration(it.owner)) }

        registry.flows.forEach(::addFlow)
        if (registry.flows.isNotEmpty()) {
            methods += ModuleMethod(
                "rn2kmpStopFlow", MethodTarget.StopFlow, listOf(BridgeParameter.Handle("subscriptionId")),
                Type.Unit, false
            )
        }

        if (referenceTypes.isNotEmpty()) {
            methods += ModuleMethod(
                name = "releaseHandle",
                target = MethodTarget.Release,
                parameters = listOf(BridgeParameter.Handle("handle")),
                returnType = Type.Unit,
                isAsync = false,
            )
        }

        val emitterNames = emitters.groupBy { it.name }.filterValues { it.size > 1 }.keys
        if (emitterNames.isNotEmpty()) {
            throw BindingException("Duplicate TurboModule emitter names: ${emitterNames.joinToString()}")
        }
        val names = methods.groupBy { it.name }.filterValues { it.size > 1 }.keys
        if (names.isNotEmpty()) throw BindingException("Duplicate TurboModule method names: ${names.joinToString()}")

        return ModuleBinding(
            methods = methods.toList(),
            emitters = emitters.toList(),
            valueTypes = valueTypes.values.toList(),
            enums = enums.values.toList(),
            referenceTypes = referenceTypes.values.toList(),
        )
    }

    fun components(): List<ComponentBinding> = registry.components.map { component ->
        val parameters = component.callable.parameters.associateBy { it.kotlinName }
        val props = mutableListOf<PropBinding>()
        val events = mutableListOf<EventBinding>()
        val defaults = mutableListOf<String>()
        component.parameterBindings.forEach { binding ->
            val parameter = parameters.getValue(binding.parameterName)
            when (binding) {
                is ComponentParameterBinding.Prop -> {
                    visitType(parameter.type)
                    props += PropBinding(
                        binding.exportedName,
                        parameter.kotlinName,
                        parameter.type,
                        parameter.hasDefaultValue
                    )
                }

                is ComponentParameterBinding.Event -> {
                    val nullable = parameter.type is Type.Nullable
                    val function = ((parameter.type as? Type.Nullable)?.inner ?: parameter.type) as Type.Function
                    if (!binding.exportedName.matches(Regex("on[A-Z].*"))) {
                        throw BindingException(
                            "Event '${binding.exportedName}' of component '${component.callable.exportedName}' " +
                                    "must be named on<Name> to be a React Native event"
                        )
                    }
                    function.parameters.forEach(::visitType)
                    events += EventBinding(
                        binding.exportedName,
                        parameter.kotlinName,
                        function,
                        nullable,
                        function.fieldNames().zip(function.parameters) { name, type -> CallbackField(name, type) },
                    )
                }

                is ComponentParameterBinding.UseDefault -> defaults += binding.parameterName
            }
        }
        ComponentBinding(component, component.callable.exportedName, props, events, defaults)
    }

    private fun ownerDeclaration(owner: CallableOwner): TypeDeclaration? = when (owner) {
        CallableOwner.TopLevel -> null
        is CallableOwner.Object -> types[owner.typeId]
        is CallableOwner.Companion -> types[owner.typeId]
        is CallableOwner.Instance -> types[owner.typeId]
    }

    private fun addReferenceMembers(declaration: TypeDeclaration.ReferenceType) {
        referenceTypes[declaration.identity.id] = declaration
        val prefix = declaration.exportedName
        val unnamed = declaration.constructors.filter { it.exportedName == null }
        declaration.constructors.forEach { constructor ->
            val suffix = constructor.exportedName
                ?: if (unnamed.size == 1) "new" else "new${unnamed.indexOf(constructor)}"
            val parameters = constructor.parameters.map { parameter(it, "${prefix}_$suffix") }
            methods += ModuleMethod(
                name = "${prefix}_$suffix",
                target = MethodTarget.Construct(declaration, constructor),
                parameters = parameters,
                returnType = Type.Declared(declaration.identity.id),
                isAsync = false,
            )
        }
        declaration.methods.forEach { addCall(it, declaration) }
        declaration.properties.forEach { addProperty(it, declaration) }
        declaration.companionId?.let { types[it] }?.let { companion ->
            // Companion members are exposed as static members of their outer class.
            if (companion is TypeDeclaration.SingletonType) addSingletonMembers(companion)
        }
    }

    private fun addSingletonMembers(declaration: TypeDeclaration.SingletonType) {
        referenceTypes[declaration.identity.id] = declaration
        declaration.methods.forEach { addCall(it, declaration) }
        declaration.properties.forEach { addProperty(it, declaration) }
    }

    /** Companion members are named after their outer class, like Kotlin call sites. */
    private fun memberName(owner: TypeDeclaration?, name: String) =
        if (owner == null) name else "${(companionOuters[owner.identity.id] ?: owner).exportedName}_$name"

    private fun instance(owner: TypeDeclaration): BridgeParameter.Instance {
        visitType(Type.Declared(owner.identity.id))
        return BridgeParameter.Instance("instance", owner)
    }

    private fun addFlow(flow: Flow) {
        val callable = flow.callable
        val owner = ownerDeclaration(callable.owner)
        val name = "rn2kmpObserve" + callable.exportedName.replaceFirstChar { it.uppercaseChar() }
        val emitter = CallbackEmitter(
            "on" + name.replaceFirstChar { it.uppercaseChar() },
            listOf(CallbackField("value", callable.returnType)),
        )
        visitType(callable.returnType)
        emitters += emitter
        val parameters = buildList {
            add(BridgeParameter.Handle("subscriptionId"))
            if (owner != null) add(instance(owner))
            callable.parameters.forEachIndexed { index, parameter ->
                // Internal labels cannot collide with the owner and subscription ID.
                add(BridgeParameter.Value("value$index", parameter.kotlinName, parameter.type, false))
            }
        }
        methods += ModuleMethod(name, MethodTarget.ObserveFlow(flow, owner, emitter), parameters, Type.Unit, false)
    }

    private fun addCall(callable: Callable, owner: TypeDeclaration?) {
        if (methods.any { (it.target as? MethodTarget.Call)?.callable == callable }) return
        if (callable.typeParameters.isNotEmpty()) {
            throw BindingException("Generic function '${callable.identity.qualifiedName}' cannot be exported to React Native")
        }
        val name = memberName(owner, callable.exportedName)
        val parameters = buildList {
            if (callable.owner is CallableOwner.Instance && owner != null) add(instance(owner))
            callable.extensionReceiver?.let {
                visitType(it)
                add(BridgeParameter.Receiver("receiver", it))
            }
            callable.parameters.forEach { add(parameter(it, name)) }
        }
        visitType(callable.returnType)
        methods += ModuleMethod(
            name,
            MethodTarget.Call(callable, owner),
            parameters,
            callable.returnType,
            callable.isSuspend
        )
    }

    private fun addProperty(property: Property, owner: TypeDeclaration?) {
        if (methods.any { (it.target as? MethodTarget.Get)?.property == property }) return
        visitType(property.type)
        val base = buildList {
            if (property.owner is CallableOwner.Instance && owner != null) add(instance(owner))
            property.extensionReceiver?.let {
                visitType(it)
                add(BridgeParameter.Receiver("receiver", it))
            }
        }
        val capitalized = property.exportedName.replaceFirstChar { it.uppercase() }
        if (property.hasGetter) {
            methods += ModuleMethod(
                memberName(owner, "get$capitalized"),
                MethodTarget.Get(property, owner),
                base,
                property.type,
                false,
            )
        }
        if (property.hasSetter) {
            methods += ModuleMethod(
                memberName(owner, "set$capitalized"),
                MethodTarget.Set(property, owner),
                base + BridgeParameter.Value("value", "value", property.type, false),
                Type.Unit,
                false,
            )
        }
    }

    private fun parameter(parameter: dev.rn2kmp.ir.callables.Parameter, methodName: String): BridgeParameter {
        val nullable = parameter.type is Type.Nullable
        val function = (parameter.type as? Type.Nullable)?.inner ?: parameter.type
        if (function is Type.Function) {
            if (function.isSuspend || function.receiver != null || function.returnType != Type.Unit || function.isComposable) {
                throw BindingException(
                    "Parameter '${parameter.kotlinName}' of '$methodName' must be a non-suspending, receiverless " +
                            "lambda returning Unit to be a JavaScript callback"
                )
            }
            function.parameters.forEach(::visitType)
            val emitter = CallbackEmitter(
                name = "on" + methodName.replaceFirstChar { it.uppercase() } +
                        parameter.exportedName.replaceFirstChar { it.uppercase() },
                fields = function.fieldNames().zip(function.parameters) { name, type ->
                    if (name == "callbackId") throw BindingException("'callbackId' is reserved in callback payloads")
                    CallbackField(name, type)
                },
            )
            emitters += emitter
            return BridgeParameter.Callback(
                safeName(parameter.exportedName),
                parameter.kotlinName,
                function,
                nullable,
                emitter
            )
        }
        visitType(parameter.type)
        val type =
            if (parameter.isVararg) Type.Collection(CollectionKind.ARRAY, listOf(parameter.type)) else parameter.type
        return BridgeParameter.Value(safeName(parameter.exportedName), parameter.kotlinName, type, parameter.isVararg)
    }

    /** Collects the declarations a type depends on, and rejects the ones that cannot cross the bridge. */
    private fun visitType(type: Type) {
        when (type) {
            is Type.Nullable -> visitType(type.inner)
            is Type.Collection -> type.arguments.forEach(::visitType)
            is Type.Declared -> {
                val declaration = types[type.declarationId]
                    ?: throw BindingException("Unknown declaration '${type.declarationId}' in the registry")
                when (declaration) {
                    is TypeDeclaration.ValueType -> {
                        if (declaration.typeParameters.isNotEmpty() || type.arguments.isNotEmpty()) {
                            throw BindingException("Generic value type '${declaration.identity.qualifiedName}' cannot cross the bridge")
                        }
                        if (declaration.identity.id in valueTypes || !visiting.add(declaration.identity.id)) {
                            if (declaration.identity.id !in valueTypes) {
                                throw BindingException("Recursive value type '${declaration.identity.qualifiedName}' cannot cross the bridge")
                            }
                            return
                        }
                        declaration.fields.forEach { visitType(it.type) }
                        visiting.remove(declaration.identity.id)
                        valueTypes[declaration.identity.id] = declaration
                    }

                    is TypeDeclaration.EnumType -> enums[declaration.identity.id] = declaration
                    is TypeDeclaration.ReferenceType, is TypeDeclaration.SingletonType ->
                        if (declaration.identity.id !in referenceTypes) {
                            referenceTypes[declaration.identity.id] = declaration
                        }
                }
            }

            is Type.Function -> throw BindingException("Function types can only be used as callback parameters")
            is Type.TypeParameter -> throw BindingException("Type parameters cannot cross the bridge")
            is Type.Primitive, Type.Unit, Type.Nothing -> Unit
        }
    }
}

/**
 * How a component prop or event field travels through Fabric.
 *
 * Fabric cannot represent null, so nullable values, objects, arrays and maps travel as
 * `UnsafeMixed` (`folly::dynamic` on iOS, `Dynamic` / `WritableMap` values on Android).
 */
enum class FabricTransport {
    BOOLEAN,
    INT32,
    FLOAT,
    DOUBLE,
    STRING,

    /** A Kotlin enum, as a string-literal union of its exported entry names. */
    ENUM,

    /** A reference handle. An empty string stands for null. */
    HANDLE,
    MIXED,
}

fun Bindings.fabricTransport(type: Type): FabricTransport = when (val shape = shape(type)) {
    is Shape.Primitive -> when (shape.kind) {
        dev.rn2kmp.ir.types.PrimitiveKind.BOOLEAN -> FabricTransport.BOOLEAN
        dev.rn2kmp.ir.types.PrimitiveKind.BYTE, dev.rn2kmp.ir.types.PrimitiveKind.SHORT,
        dev.rn2kmp.ir.types.PrimitiveKind.INT, dev.rn2kmp.ir.types.PrimitiveKind.UBYTE,
        dev.rn2kmp.ir.types.PrimitiveKind.USHORT,
            -> FabricTransport.INT32

        dev.rn2kmp.ir.types.PrimitiveKind.FLOAT -> FabricTransport.FLOAT
        dev.rn2kmp.ir.types.PrimitiveKind.LONG, dev.rn2kmp.ir.types.PrimitiveKind.UINT,
        dev.rn2kmp.ir.types.PrimitiveKind.ULONG, dev.rn2kmp.ir.types.PrimitiveKind.DOUBLE,
            -> FabricTransport.DOUBLE

        dev.rn2kmp.ir.types.PrimitiveKind.CHAR, dev.rn2kmp.ir.types.PrimitiveKind.STRING -> FabricTransport.STRING
    }

    is Shape.Enum -> if (shape.declaration.entries.isEmpty()) FabricTransport.MIXED else FabricTransport.ENUM
    is Shape.Reference -> FabricTransport.HANDLE
    is Shape.Nullable -> if (shape.inner is Shape.Reference) FabricTransport.HANDLE else FabricTransport.MIXED
    is Shape.Array, is Shape.Dictionary, is Shape.Value -> FabricTransport.MIXED
    Shape.Void -> throw BindingException("Unit cannot be a component prop or event field")
}
