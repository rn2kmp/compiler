package dev.rn2kmp.frontend.ksp

import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.Modifier
import dev.rn2kmp.ir.types.*

internal class ClassAnalyzer(
    private val types: TypeResolver,
    private val callables: CallableAnalyzer,
    private val discover: (KSClassDeclaration) -> Unit,
) {
    fun analyze(declaration: KSClassDeclaration): TypeDeclaration {
        declaration.requireAccessible()
        if (Modifier.INNER in declaration.modifiers) unsupported(declaration, "inner classes")
        val reference = declaration.annotation(ExportAnnotation.CLASS)
        val value = declaration.annotation(ExportAnnotation.TYPE)
        if (reference != null && value != null) {
            invalid(declaration, "ReactNativeClass and ReactNativeType are mutually exclusive")
        }
        val kind = declaration.kotlinKind()
        val identity = declaration.identity(declaration.typeId())
        val isSource = declaration.containingFile != null
        val isExported = isSource && (reference != null || value != null)
        val exportedName = (reference ?: value)?.exportedName(identity.kotlinName, declaration)
            ?: if (isExported) exportName(identity.kotlinName, declaration) else identity.kotlinName
        return when (kind) {
            KotlinTypeKind.OBJECT, KotlinTypeKind.COMPANION_OBJECT -> {
                if (value != null) invalid(declaration, "A singleton cannot be exported by value")
                TypeDeclaration.SingletonType(identity, exportedName, kind, emptyList(), emptyList(), isExported)
            }

            KotlinTypeKind.ENUM -> {
                if (reference != null) invalid(declaration, "An enum cannot be exported by reference")
                val entries = declaration.declarations.filterIsInstance<KSClassDeclaration>()
                    .filter { it.classKind == ClassKind.ENUM_ENTRY }.map { entry ->
                        val name = entry.simpleName.asString()
                        EnumEntry(name, exportName(name, entry))
                    }.toList()
                TypeDeclaration.EnumType(identity, exportedName, kind, entries, isExported)
            }

            else -> {
                val isValue = value != null || (reference == null &&
                        (kind == KotlinTypeKind.DATA_CLASS || kind == KotlinTypeKind.VALUE_CLASS))
                if (isValue) {
                    if (kind == KotlinTypeKind.INTERFACE || Modifier.ABSTRACT in declaration.modifiers ||
                        Modifier.SEALED in declaration.modifiers
                    ) {
                        invalid(declaration, "A value type must be constructible through a public primary constructor")
                    }
                    val constructor = declaration.primaryConstructor
                        ?: invalid(declaration, "A value type requires a public primary constructor")
                    val construction = callables.constructor(constructor, declaration, null)
                    val declaredProperties = declaration.getDeclaredProperties().filter { it.extensionReceiver == null }
                        .associateBy { it.simpleName.asString() }
                    val fields = construction.parameters.zip(constructor.parameters).map { (parameter, symbol) ->
                        val property = declaredProperties[parameter.kotlinName]
                        if (parameter.isVararg || (!symbol.isVal && !symbol.isVar) || property == null ||
                            types.resolve(property.type) != parameter.type || !property.isAccessible() ||
                            property.extensionReceiver != null
                        ) {
                            unsupported(
                                constructor,
                                "value constructor parameter '${parameter.kotlinName}' without a matching public property"
                            )
                        }
                        val annotation = property.annotation(ExportAnnotation.PROPERTY)
                        ValueField(
                            parameter.kotlinName,
                            annotation?.exportedName(parameter.kotlinName, property) ?: parameter.exportedName,
                            parameter.type,
                            property.isMutable,
                        )
                    }
                    TypeDeclaration.ValueType(
                        identity,
                        exportedName,
                        kind,
                        types.typeParameters(declaration.typeParameters, identity.id),
                        fields,
                        ValueConstruction(construction, fields.map { FieldBinding(it.kotlinName, it.kotlinName) }),
                        emptyList(),
                        isExported,
                    )
                } else {
                    val companion = if (isSource) declaration.declarations.filterIsInstance<KSClassDeclaration>()
                        .firstOrNull { it.isCompanionObject && it.isAccessible() } else null
                    companion?.let(discover)
                    val primary = declaration.primaryConstructor?.takeIf {
                        isExported && declaration.isConstructible() && it.isAccessible() &&
                                it.annotation(ExportAnnotation.FUNCTION) == null
                    }
                    val constructors = listOfNotNull(primary?.let { callables.constructor(it, declaration, null) })
                    val superTypes = if (isSource) declaration.superTypes.filterNot {
                        it.resolve()
                            .let { type -> !type.isError && type.declaration.qualifiedName?.asString() == "kotlin.Any" }
                    }.map { types.resolve(it) }.toList() else emptyList()
                    TypeDeclaration.ReferenceType(
                        identity, exportedName, kind, types.typeParameters(declaration.typeParameters, identity.id),
                        constructors, emptyList(), emptyList(), companion?.typeId(), superTypes, isExported,
                    )
                }
            }
        }
    }

    private fun KSClassDeclaration.kotlinKind(): KotlinTypeKind = when (classKind) {
        ClassKind.ENUM_CLASS -> KotlinTypeKind.ENUM
        ClassKind.INTERFACE -> KotlinTypeKind.INTERFACE
        ClassKind.OBJECT -> if (isCompanionObject) KotlinTypeKind.COMPANION_OBJECT else KotlinTypeKind.OBJECT
        ClassKind.CLASS -> when {
            Modifier.VALUE in modifiers -> KotlinTypeKind.VALUE_CLASS
            Modifier.DATA in modifiers -> KotlinTypeKind.DATA_CLASS
            else -> KotlinTypeKind.CLASS
        }

        else -> unsupported(this, "type declaration of kind $classKind")
    }
}
