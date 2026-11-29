package dev.rn2kmp.frontend.ksp

import com.google.devtools.ksp.symbol.*
import dev.rn2kmp.ir.callables.*
import dev.rn2kmp.ir.components.Component
import dev.rn2kmp.ir.components.ComponentEvent
import dev.rn2kmp.ir.components.ComponentParameterBinding
import dev.rn2kmp.ir.components.ComponentProp
import dev.rn2kmp.ir.types.Type
import kotlinx.serialization.json.Json
import java.security.MessageDigest

internal class CallableAnalyzer(private val types: TypeResolver) {
    val declarations = mutableMapOf<String, KSDeclaration>()

    fun function(declaration: KSFunctionDeclaration, annotation: KSAnnotation): Callable {
        declaration.requireAccessible()
        val qualifiedName = declaration.qualifiedName()
        val placeholder = types.scope(declaration.typeParameters, "")
        val receiver = declaration.extensionReceiver?.let { types.resolve(it, placeholder) }
        val parameters = declaration.parameters.map { parameter(it, placeholder) }
        val generics = types.typeParameters(declaration.typeParameters, "", placeholder)
        val returnType = declaration.returnType
            ?: throw UnresolvedType(declaration, "Cannot resolve return type of '$qualifiedName'")
        val kotlinSignature = buildString {
            append(Modifier.SUSPEND in declaration.modifiers)
            append(':')
            append(Json.encodeToString(receiver))
            append(':')
            append(signature(parameters))
            append(':')
            append(Json.encodeToString(generics.map { it.upperBounds }))
            append(':')
            append(Json.encodeToString(types.resolve(returnType, placeholder)))
        }
        val id = "function:$qualifiedName:${digest(kotlinSignature)}"
        val scope = types.scope(declaration.typeParameters, id)
        declarations[id] = declaration
        return Callable(
            identity = declaration.identity(id, qualifiedName),
            exportedName = annotation.exportedName(declaration.simpleName.asString(), declaration),
            owner = owner(declaration),
            extensionReceiver = declaration.extensionReceiver?.let { types.resolve(it, scope) },
            parameters = declaration.parameters.map { parameter(it, scope) },
            returnType = types.resolve(returnType, scope),
            isSuspend = Modifier.SUSPEND in declaration.modifiers,
            typeParameters = types.typeParameters(declaration.typeParameters, id, scope),
            sourceFileName = declaration.sourceFileName(),
        )
    }

    fun constructor(
        declaration: KSFunctionDeclaration,
        owner: KSClassDeclaration,
        annotation: KSAnnotation?,
    ): Constructor {
        declaration.requireAccessible()
        val parameters = declaration.parameters.map { parameter(it, emptyMap()) }
        return Constructor(
            id = "constructor:${owner.qualifiedName()}:${digest(signature(parameters))}",
            parameters = parameters,
            isPrimary = declaration == owner.primaryConstructor,
            exportedName = annotation?.arguments?.firstOrNull { it.name?.asString() == "name" }
                ?.value?.let { it as String }?.takeIf { it.isNotEmpty() }?.let { exportName(it, declaration) },
        )
    }

    fun property(declaration: KSPropertyDeclaration, annotation: KSAnnotation): Property {
        declaration.requireAccessible()
        if (declaration.typeParameters.isNotEmpty()) {
            unsupported(declaration, "properties with their own type parameters")
        }
        val receiver = declaration.extensionReceiver?.let { types.resolve(it) }
        val id = "property:${declaration.qualifiedName()}:${digest(Json.encodeToString(receiver))}"
        declarations[id] = declaration
        return Property(
            identity = declaration.identity(id),
            exportedName = annotation.exportedName(declaration.simpleName.asString(), declaration),
            owner = owner(declaration),
            extensionReceiver = receiver,
            type = types.resolve(declaration.type),
            isMutable = declaration.isMutable,
            hasGetter = declaration.getter?.modifiers?.isAccessibleAccessor() ?: true,
            hasSetter = declaration.isMutable && (declaration.setter?.modifiers?.isAccessibleAccessor() ?: true),
            sourceFileName = declaration.sourceFileName(),
        )
    }

    fun component(declaration: KSFunctionDeclaration, annotation: KSAnnotation): Component {
        if (declaration.annotations.named(COMPOSABLE) == null) {
            invalid(declaration, "ReactNativeComponent requires androidx.compose.runtime.Composable")
        }
        if (owner(declaration) is CallableOwner.Instance || declaration.extensionReceiver != null) {
            unsupported(declaration, "components that require an instance or extension receiver")
        }
        val callable = function(declaration, annotation)
        if (callable.returnType != Type.Unit || callable.isSuspend) {
            invalid(declaration, "An exported composable must return Unit and cannot be suspend")
        }
        val bindings = callable.parameters.zip(declaration.parameters).map { (parameter, symbol) ->
            val type = (parameter.type as? Type.Nullable)?.inner ?: parameter.type
            val useDefault = (type is Type.Function && type.isComposable) ||
                    (type is Type.Declared && type.declarationId == "type:androidx.compose.ui.Modifier")
            when {
                useDefault -> {
                    if (!parameter.hasDefaultValue) {
                        unsupported(symbol, "a required Compose Modifier or composable slot")
                    }
                    ComponentParameterBinding.UseDefault(parameter.kotlinName)
                }

                type is Type.Function && !type.isSuspend && type.receiver == null && type.returnType == Type.Unit ->
                    ComponentParameterBinding.Event(parameter.kotlinName, parameter.exportedName)

                else -> ComponentParameterBinding.Prop(parameter.kotlinName, parameter.exportedName)
            }
        }
        return Component(
            callable = callable,
            props = bindings.filterIsInstance<ComponentParameterBinding.Prop>().map {
                ComponentProp(it.parameterName, it.exportedName)
            },
            events = bindings.filterIsInstance<ComponentParameterBinding.Event>().map {
                ComponentEvent(it.parameterName, it.exportedName)
            },
            parameterBindings = bindings,
        )
    }

    private fun parameter(declaration: KSValueParameter, scope: Map<KSTypeParameter, Type>): Parameter {
        val name = declaration.name?.asString() ?: unsupported(declaration, "an unnamed Kotlin parameter")
        return Parameter(
            name,
            exportName(name, declaration),
            types.resolve(declaration.type, scope),
            declaration.hasDefault,
            declaration.isVararg
        )
    }

    private fun owner(declaration: KSDeclaration): CallableOwner {
        val parent = declaration.parentDeclaration ?: return CallableOwner.TopLevel
        if (parent !is KSClassDeclaration) invalid(declaration, "Local declarations cannot be exported")
        return when {
            parent.isCompanionObject -> CallableOwner.Companion(parent.typeId())
            parent.classKind == ClassKind.OBJECT -> CallableOwner.Object(parent.typeId())
            else -> CallableOwner.Instance(parent.typeId())
        }
    }

    private fun KSDeclaration.sourceFileName(): String? =
        if (parentDeclaration == null) containingFile?.fileName?.removeSuffix(".kt") else null

    private fun digest(signature: String): String =
        MessageDigest.getInstance("SHA-256").digest(signature.encodeToByteArray()).toHexString()

    private fun signature(parameters: List<Parameter>): String =
        Json.encodeToString(parameters.map { it.type to it.isVararg })

    private fun Set<Modifier>.isAccessibleAccessor(): Boolean =
        none { it == Modifier.PRIVATE || it == Modifier.PROTECTED || it == Modifier.INTERNAL }
}
