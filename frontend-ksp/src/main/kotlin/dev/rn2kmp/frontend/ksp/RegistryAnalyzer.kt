package dev.rn2kmp.frontend.ksp

import com.google.devtools.ksp.isConstructor
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.symbol.*
import dev.rn2kmp.ir.callables.*
import dev.rn2kmp.ir.callables.Function
import dev.rn2kmp.ir.components.Component
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.CollectionKind
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

internal class RegistryAnalyzer(private val logger: KSPLogger) {
    private val types = mutableMapOf<String, TypeDeclaration>()
    private val visiting = mutableSetOf<String>()
    private val functions = mutableListOf<Callable>()
    private val constructors = mutableMapOf<String, MutableList<Constructor>>()
    private val properties = mutableListOf<Property>()
    private val flows = mutableListOf<Flow>()
    private val components = mutableListOf<Component>()
    private val typeSources = mutableMapOf<String, KSClassDeclaration>()
    private val exportedTypeSources = mutableMapOf<String, KSClassDeclaration>()
    private val typeResolver = TypeResolver { discover(it) }
    private val callables = CallableAnalyzer(typeResolver)
    private val classes = ClassAnalyzer(typeResolver, callables) { discover(it) }

    private val errors = mutableMapOf<Pair<Location, String>, InvalidExposure>()
    val unresolved = mutableListOf<UnresolvedType>()

    fun analyze(roots: List<KSAnnotated>): Pair<Registry?, List<KSAnnotated>> {
        for (declaration in roots.filterIsInstance<KSClassDeclaration>()) {
            if (declaration.annotation(ExportAnnotation.CLASS) == null &&
                declaration.annotation(ExportAnnotation.TYPE) == null
            ) continue
            val name = declaration.qualifiedName?.asString() ?: continue
            val previous = exportedTypeSources.putIfAbsent(name, declaration)
            if (previous != null) {
                val message = "Multiple declarations of '$name' are annotated for export. Choose one export site."
                errors[declaration.location to message] = InvalidExposure(declaration, message)
            }
        }
        val deferred = roots.filter { root ->
            try {
                analyze(root)
                false
            } catch (problem: UnresolvedType) {
                unresolved += problem
                true
            } catch (problem: InvalidExposure) {
                errors[problem.symbol.location to problem.message.orEmpty()] = problem
                false
            }
        }
        val registry = if (deferred.isEmpty() && errors.isEmpty()) buildRegistry() else null
        errors.values.forEach { logger.error(it.message.orEmpty(), it.symbol) }
        return registry to deferred
    }

    private fun analyze(symbol: KSAnnotated) {
        val annotations = ExportAnnotation.entries.mapNotNull { kind -> symbol.annotation(kind)?.let { kind to it } }
        if (annotations.isEmpty()) return
        if (annotations.size > 1) invalid(symbol, "A declaration may have only one RN2KMP export annotation")
        val (kind, annotation) = annotations.single()
        val parent = (symbol as? KSDeclaration)?.parentDeclaration as? KSClassDeclaration
        when (kind) {
            ExportAnnotation.CLASS, ExportAnnotation.TYPE -> {
                if (symbol !is KSClassDeclaration) invalid(
                    symbol,
                    "This RN2KMP annotation requires a class, enum or object"
                )
                discover(symbol)
            }

            ExportAnnotation.FUNCTION -> {
                if (symbol !is KSFunctionDeclaration) invalid(
                    symbol,
                    "ReactNativeFunction requires a function or constructor"
                )
                symbol.requireAccessible()
                if (symbol.annotations.named(COMPOSABLE) != null) {
                    invalid(symbol, "A composable function must use ReactNativeComponent")
                }
                val owner = parent?.let { discover(it) }
                if (symbol.isConstructor()) {
                    if (parent == null || owner !is TypeDeclaration.ReferenceType || !parent.isConstructible()) {
                        invalid(symbol, "ReactNativeFunction can export constructors only for concrete reference types")
                    }
                    val constructor = callables.constructor(symbol, parent, annotation)
                    constructors.getOrPut(owner.identity.id, ::mutableListOf).add(constructor)
                } else {
                    functions += callables.function(symbol, annotation)
                }
            }

            ExportAnnotation.PROPERTY -> {
                if (symbol !is KSPropertyDeclaration) invalid(symbol, "ReactNativeProperty requires a property")
                symbol.requireAccessible()
                val owner = parent?.let { discover(it) }
                val isValueField = owner is TypeDeclaration.ValueType && symbol.extensionReceiver == null &&
                        owner.fields.any { it.kotlinName == symbol.simpleName.asString() }
                if (!isValueField) {
                    val property = callables.property(symbol, annotation)
                    properties += property
                }
            }

            ExportAnnotation.FLOW -> {
                if (symbol !is KSDeclaration) invalid(symbol, "ReactNativeFlow requires a property or function")
                if (parent != null && (discover(parent) !is TypeDeclaration.ReferenceType ||
                            parent.annotation(ExportAnnotation.CLASS) == null)
                ) {
                    invalid(symbol, "ReactNativeFlow members must belong to a reference type exported with ReactNativeClass")
                }
                flows += callables.flow(symbol, annotation)
            }

            ExportAnnotation.COMPONENT -> {
                if (symbol !is KSFunctionDeclaration || symbol.isConstructor()) {
                    invalid(symbol, "ReactNativeComponent requires a composable function")
                }
                val component = callables.component(symbol, annotation)
                parent?.let { discover(it) }
                components += component
            }
        }
    }

    private fun discover(symbol: KSClassDeclaration): TypeDeclaration? {
        val declaration = exportedTypeSources[symbol.qualifiedName()] ?: symbol
        val id = declaration.typeId()
        types[id]?.let { return it }
        if (!visiting.add(id)) return null
        try {
            return classes.analyze(declaration).also {
                typeSources[id] = declaration
                types[id] = it
            }
        } finally {
            visiting.remove(id)
        }
    }

    private fun buildRegistry(): Registry? {
        validateNames()
        if (errors.isNotEmpty()) return null

        val functionsByOwner = functions.sortedBy { it.identity.id }.groupBy { it.owner.typeId() }
        val propertiesByOwner = properties.sortedBy { it.identity.id }.groupBy { it.owner.typeId() }
        val declarations = types.values.sortedBy { it.identity.id }.map { type ->
            val id = type.identity.id
            val methods = functionsByOwner[id].orEmpty()
            val members = propertiesByOwner[id].orEmpty()
            when (type) {
                is TypeDeclaration.ValueType -> type.copy(methods = methods)
                is TypeDeclaration.ReferenceType -> type.copy(
                    constructors = (type.constructors + constructors[id].orEmpty()).sortedBy { it.id },
                    methods = methods,
                    properties = members,
                )

                is TypeDeclaration.SingletonType -> type.copy(methods = methods, properties = members)
                is TypeDeclaration.EnumType -> type
            }
        }
        return Registry(
            functions = functions.filter {
                val owner = types[it.owner.typeId()]
                owner == null || owner is TypeDeclaration.EnumType
            }.sortedBy { it.identity.id }.map(::Function),
            components = components.sortedBy { it.callable.identity.id },
            flows = flows.sortedBy { it.callable.identity.id },
            types = declarations,
            properties = properties.filter {
                val owner = types[it.owner.typeId()]
                owner == null || owner is TypeDeclaration.EnumType || owner is TypeDeclaration.ValueType
            }.sortedBy { it.identity.id },
        )
    }

    private fun CallableOwner.typeId(): String? = when (this) {
        CallableOwner.TopLevel -> null
        is CallableOwner.Instance -> typeId
        is CallableOwner.Object -> typeId
        is CallableOwner.Companion -> typeId
    }

    private fun isFlowPayload(type: Type, visiting: MutableSet<String>): Boolean = when (type) {
        is Type.Primitive -> type.kind != PrimitiveKind.CHAR
        is Type.Nullable -> isFlowPayload(type.inner, visiting)
        is Type.Collection -> when (type.kind) {
            CollectionKind.MAP, CollectionKind.MUTABLE_MAP ->
                type.arguments.firstOrNull() == Type.Primitive(PrimitiveKind.STRING) &&
                        isFlowPayload(type.arguments[1], visiting)
            else -> type.arguments.all { isFlowPayload(it, visiting) }
        }
        is Type.Declared -> {
            val declaration = types[type.declarationId]
            when {
                declaration is TypeDeclaration.EnumType -> true
                declaration !is TypeDeclaration.ValueType || type.arguments.isNotEmpty() -> false
                !visiting.add(type.declarationId) -> true
                else -> declaration.fields.all { isFlowPayload(it.type, visiting) }
                    .also { visiting.remove(type.declarationId) }
            }
        }
        else -> false
    }

    private fun validateNames() {
        val ids = mutableSetOf<String>()
        val names = mutableMapOf<Pair<CallableOwner, String>, KSDeclaration>()

        fun register(owner: CallableOwner, name: String, id: String, source: KSDeclaration) {
            val previous = names.putIfAbsent(owner to name, source)
            val message = when {
                !ids.add(id) -> "Multiple exported declarations have the same Kotlin identity '$id'"
                previous != null -> "Exported name '$name' conflicts with '${previous.qualifiedName?.asString()}'. Use a distinct annotation name."
                else -> return
            }
            errors[source.location to message] = InvalidExposure(source, message)
        }

        for (function in functions + components.map { it.callable }) {
            register(
                function.owner,
                function.exportedName,
                function.identity.id,
                callables.declarations.getValue(function.identity.id)
            )
        }
        for (property in properties) {
            register(
                property.owner,
                property.exportedName,
                property.identity.id,
                callables.declarations.getValue(property.identity.id)
            )
        }
        for ((flow) in flows) {
            val source = callables.declarations.getValue(flow.identity.id)
            val hook = "use" + flow.exportedName.replaceFirstChar { it.uppercaseChar() }
            register(CallableOwner.TopLevel, hook, flow.identity.id, source)
            if (!isFlowPayload(flow.returnType, mutableSetOf())) {
                val message = "ReactNativeFlow requires a payload that crosses the bridge by value"
                errors[source.location to message] = InvalidExposure(source, message)
            }
        }
        for (type in types.values) {
            val id = type.identity.id
            val source = typeSources.getValue(id)
            if (type.isExported) register(CallableOwner.TopLevel, type.exportedName, id, source)
            if (type is TypeDeclaration.ValueType) {
                for (field in type.fields) {
                    register(CallableOwner.Instance(id), field.exportedName, "$id.${field.kotlinName}", source)
                }
            }
            if (type is TypeDeclaration.ReferenceType) {
                val exported = type.constructors + constructors[id].orEmpty()
                for ((name, overloads) in exported.groupBy { it.exportedName }) {
                    if (overloads.size < 2) continue
                    val message = "Multiple exported constructors use the name ${name ?: "(default)"}"
                    errors[source.location to message] = InvalidExposure(source, message)
                }
            }
        }
    }
}
