package dev.rn2kmp.frontend.ksp

import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.symbol.*
import dev.rn2kmp.ir.declarations.DeclarationIdentity

internal enum class ExportAnnotation(simpleName: String) {
    FUNCTION("ReactNativeFunction"),
    FLOW("ReactNativeFlow"),
    PROPERTY("ReactNativeProperty"),
    COMPONENT("ReactNativeComponent"),
    CLASS("ReactNativeClass"),
    TYPE("ReactNativeType");

    val qualifiedName = "dev.rn2kmp.annotations.$simpleName"
}

internal const val COMPOSABLE = "androidx.compose.runtime.Composable"

internal fun Sequence<KSAnnotation>.named(name: String): KSAnnotation? =
    firstOrNull { it.annotationType.annotationClassName() == name }

private tailrec fun KSTypeReference.annotationClassName(): String? {
    val type = resolve()
    if (type.isError) return null
    val declaration = type.declaration
    return if (declaration is KSTypeAlias) declaration.type.annotationClassName() else declaration.qualifiedName?.asString()
}

internal fun KSAnnotated.annotation(kind: ExportAnnotation): KSAnnotation? =
    annotations.named(kind.qualifiedName)

internal fun KSAnnotation.exportedName(fallback: String, symbol: KSNode): String {
    val name = arguments.firstOrNull { it.name?.asString() == "name" }?.value as? String
    return exportName(name.orEmpty().ifEmpty { fallback }, symbol)
}

private val exportedIdentifier = Regex("[A-Za-z_\$][A-Za-z0-9_\$]*")

internal fun exportName(name: String, symbol: KSNode): String {
    if (!exportedIdentifier.matches(name)) {
        invalid(symbol, "'$name' is not a valid exported identifier")
    }
    return name
}

internal class InvalidExposure(val symbol: KSNode, message: String) : RuntimeException(message)
internal class UnresolvedType(val symbol: KSNode, message: String) : RuntimeException(message)

internal fun invalid(symbol: KSNode, message: String): Nothing =
    throw InvalidExposure(symbol, message)

internal fun unsupported(symbol: KSNode, detail: String): Nothing =
    invalid(symbol, "The RN2KMP IR cannot represent $detail")

internal fun KSDeclaration.qualifiedName(): String =
    qualifiedName?.asString() ?: invalid(this, "The declaration must have a qualified Kotlin name")

internal fun KSDeclaration.identity(id: String, qualified: String = qualifiedName()) =
    DeclarationIdentity(id, packageName.asString(), simpleName.asString(), qualified)

internal fun KSDeclaration.isAccessible(): Boolean =
    getVisibility() == Visibility.PUBLIC && (parentDeclaration?.isAccessible() ?: true)

internal fun KSDeclaration.requireAccessible() {
    if (!isAccessible()) invalid(this, "The declaration and its containing declarations must be public")
}

internal fun KSClassDeclaration.typeId(): String = "type:${qualifiedName()}"

internal fun KSClassDeclaration.isConstructible(): Boolean =
    classKind == ClassKind.CLASS && Modifier.ABSTRACT !in modifiers && Modifier.SEALED !in modifiers
