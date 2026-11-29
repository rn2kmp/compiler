package dev.rn2kmp.frontend.ksp

import com.google.devtools.ksp.symbol.*
import dev.rn2kmp.ir.types.CollectionKind
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeParameter

internal class TypeResolver(private val discover: (KSClassDeclaration) -> Unit) {
    fun resolve(reference: KSTypeReference, parameters: Map<KSTypeParameter, Type> = emptyMap()): Type {
        val element = reference.element?.unparenthesized()
        when (element) {
            is KSDefNonNullReference -> unsupported(reference, "definitely non-null types")
            is KSDynamicReference -> unsupported(reference, "dynamic types")
        }
        val type = reference.resolve()
        if (type.isError) throw UnresolvedType(reference, "Cannot resolve Kotlin type '$reference'")
        if (type.nullability == Nullability.PLATFORM) unsupported(reference, "platform type '$type'")

        val declaration = type.declaration
        val name = declaration.qualifiedName?.asString().orEmpty()
        val annotations = { reference.annotations + type.annotations }
        val result = when (declaration) {
            is KSTypeParameter -> parameters[declaration] ?: run {
                val owner = declaration.parentDeclaration as? KSClassDeclaration
                    ?: unsupported(reference, "unbound type parameter '${declaration.name.asString()}'")
                Type.TypeParameter(parameterId(owner.typeId(), declaration.name.asString()))
            }

            is KSTypeAlias -> {
                val arguments = arguments(type, reference, parameters)
                if (arguments.size != declaration.typeParameters.size) {
                    unsupported(reference, "type alias '$name' with missing type arguments")
                }
                resolve(declaration.type, parameters + declaration.typeParameters.zip(arguments))
            }

            is KSClassDeclaration -> when {
                type.isFunctionType || type.isSuspendFunctionType -> {
                    if (annotations().named("kotlin.ContextFunctionTypeParams") != null) {
                        unsupported(reference, "function types with context parameters")
                    }
                    val callable = element as? KSCallableReference
                    if (callable != null) {
                        val arity = callable.functionParameters.size + if (callable.receiverType != null) 2 else 1
                        if (type.arguments.size > arity) unsupported(
                            reference,
                            "function types with context parameters"
                        )
                        Type.Function(
                            receiver = callable.receiverType?.let { resolve(it, parameters) },
                            parameters = callable.functionParameters.map { resolve(it.type, parameters) },
                            returnType = resolve(callable.returnType, parameters),
                            isSuspend = type.isSuspendFunctionType,
                            isComposable = annotations().named(COMPOSABLE) != null,
                            parameterNames = callable.functionParameters.mapIndexed { index, parameter ->
                                parameter.name?.asString()?.takeIf { it.isNotEmpty() && it != "_" }
                                    ?: parameterName(type, index, callable.receiverType != null)
                            },
                        )
                    } else {
                        val arguments = arguments(type, reference, parameters)
                        val hasReceiver = annotations().named("kotlin.ExtensionFunctionType") != null
                        if (arguments.size < if (hasReceiver) 2 else 1) {
                            unsupported(reference, "function type '$type' without a complete signature")
                        }
                        Type.Function(
                            receiver = if (hasReceiver) arguments.first() else null,
                            parameters = arguments.dropLast(1).drop(if (hasReceiver) 1 else 0),
                            returnType = arguments.last(),
                            isSuspend = type.isSuspendFunctionType,
                            isComposable = annotations().named(COMPOSABLE) != null,
                            parameterNames = List(arguments.size - 1 - if (hasReceiver) 1 else 0) {
                                parameterName(type, it, hasReceiver)
                            },
                        )
                    }
                }

                name == "kotlin.Unit" -> Type.Unit
                name == "kotlin.Nothing" -> Type.Nothing
                name in primitives -> Type.Primitive(primitives.getValue(name))
                name in collections -> Type.Collection(
                    collections.getValue(name),
                    arguments(type, reference, parameters)
                )

                name in primitiveArrays -> unsupported(reference, "specialized Kotlin array '$name'")
                else -> {
                    val arguments = arguments(type, reference, parameters)
                    if (Modifier.INNER in declaration.modifiers || arguments.size != declaration.typeParameters.size) {
                        unsupported(reference, "inner or raw type '$type'")
                    }
                    discover(declaration)
                    Type.Declared(declaration.typeId(), arguments)
                }
            }

            else -> unsupported(reference, "Kotlin type '$type'")
        }
        val decorated = if (result is Type.Function && annotations().named(COMPOSABLE) != null) {
            result.copy(isComposable = true)
        } else {
            result
        }
        val nullable =
            if (declaration is KSTypeParameter) type.isMarkedNullable else type.nullability == Nullability.NULLABLE
        return if (nullable && decorated !is Type.Nullable) Type.Nullable(decorated) else decorated
    }

    fun typeParameters(
        declarations: List<KSTypeParameter>,
        id: String,
        parameters: Map<KSTypeParameter, Type> = scope(declarations, id),
    ): List<TypeParameter> = declarations.map { declaration ->
        val name = declaration.name.asString()
        if (declaration.isReified || declaration.variance != Variance.INVARIANT) {
            unsupported(declaration, "reified or variant declaration-site type parameter '$name'")
        }
        val upperBounds = declaration.bounds.filterNot {
            val type = it.resolve()
            // An omitted bound and an explicit Any? have the same constraint.
            !type.isError && type.nullability == Nullability.NULLABLE &&
                    type.declaration.qualifiedName?.asString() == "kotlin.Any"
        }.map { resolve(it, parameters) }.toList()
        TypeParameter(parameterId(id, name), name, upperBounds)
    }

    fun scope(parameters: List<KSTypeParameter>, id: String): Map<KSTypeParameter, Type> =
        parameters.associateWith { Type.TypeParameter(parameterId(id, it.name.asString())) }

    private fun arguments(
        type: KSType,
        reference: KSTypeReference,
        parameters: Map<KSTypeParameter, Type>,
    ): List<Type> {
        val written = reference.element?.unparenthesized()?.typeArguments
        val arguments = if (written != null && written.size == type.arguments.size) written else type.arguments
        return arguments.map { argument ->
            val argumentType = argument.type
                ?: unsupported(reference, "star projection in '$type'")
            if (argument.variance != Variance.INVARIANT) {
                unsupported(reference, "use-site variance in '$type'")
            }
            resolve(argumentType, parameters)
        }
    }

    /** Reads the `kotlin.ParameterName` annotation Kotlin attaches to named function type arguments. */
    private fun parameterName(type: KSType, index: Int, hasReceiver: Boolean): String? {
        val argument = type.arguments.getOrNull(index + if (hasReceiver) 1 else 0) ?: return null
        val annotations = (argument.type?.annotations.orEmpty() + argument.annotations +
                (argument.type?.resolve()?.annotations.orEmpty()))
        return annotations.named("kotlin.ParameterName")?.arguments?.firstOrNull()?.value as? String
    }

    private tailrec fun KSReferenceElement.unparenthesized(): KSReferenceElement =
        if (this is KSParenthesizedReference) element.unparenthesized() else this

    private companion object {
        fun parameterId(ownerId: String, name: String): String = "$ownerId#type:$name"

        val primitives = mapOf(
            "kotlin.Boolean" to PrimitiveKind.BOOLEAN,
            "kotlin.Byte" to PrimitiveKind.BYTE,
            "kotlin.Short" to PrimitiveKind.SHORT,
            "kotlin.Int" to PrimitiveKind.INT,
            "kotlin.Long" to PrimitiveKind.LONG,
            "kotlin.Float" to PrimitiveKind.FLOAT,
            "kotlin.Double" to PrimitiveKind.DOUBLE,
            "kotlin.Char" to PrimitiveKind.CHAR,
            "kotlin.String" to PrimitiveKind.STRING,
            "kotlin.UByte" to PrimitiveKind.UBYTE,
            "kotlin.UShort" to PrimitiveKind.USHORT,
            "kotlin.UInt" to PrimitiveKind.UINT,
            "kotlin.ULong" to PrimitiveKind.ULONG,
        )
        val primitiveArrays = primitives.keys.filterNot { it == "kotlin.String" }.map { "${it}Array" }.toSet()
        val collections = mapOf(
            "kotlin.collections.List" to CollectionKind.LIST,
            "kotlin.collections.MutableList" to CollectionKind.MUTABLE_LIST,
            "kotlin.collections.Set" to CollectionKind.SET,
            "kotlin.collections.MutableSet" to CollectionKind.MUTABLE_SET,
            "kotlin.collections.Map" to CollectionKind.MAP,
            "kotlin.collections.MutableMap" to CollectionKind.MUTABLE_MAP,
            "kotlin.Array" to CollectionKind.ARRAY,
        )
    }
}
