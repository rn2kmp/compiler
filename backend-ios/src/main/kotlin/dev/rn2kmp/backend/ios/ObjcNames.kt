package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.bindings.BindingException
import dev.rn2kmp.ir.bindings.Bindings
import dev.rn2kmp.ir.bindings.Runtime
import dev.rn2kmp.ir.types.KotlinTypeKind
import dev.rn2kmp.ir.types.TypeDeclaration

/**
 * Objective-C names of Kotlin declarations, as exported by Kotlin/Native in a framework.
 *
 * The rules follow the Kotlin/Native Objective-C export: classes are prefixed by the framework
 * name, top-level declarations live on a `<File>Kt` facade, the first parameter label is
 * appended to the method name, and names clashing with Objective-C conventions are mangled.
 */
internal class ObjcNames(private val bindings: Bindings, private val framework: String) {
    /** Class or protocol name of a declaration. Nested classes concatenate their outer names. */
    fun className(declaration: TypeDeclaration): String =
        className(declaration.identity.qualifiedName, declaration.identity.packageName)

    fun className(qualifiedName: String, packageName: String): String {
        val nested = qualifiedName.removePrefix(packageName).removePrefix(".")
        return framework + nested.split('.').joinToString("") { it }
    }

    /** Objective-C type of a reference to a declaration. */
    fun reference(declaration: TypeDeclaration): String = when (declaration.kotlinKind) {
        KotlinTypeKind.INTERFACE -> "id<${className(declaration)}>"
        KotlinTypeKind.VALUE_CLASS -> throw BindingException(
            "Value class '${declaration.identity.qualifiedName}' is exported as an opaque object to Objective-C " +
                    "and cannot cross the iOS bridge"
        )

        else -> "${className(declaration)} *"
    }

    /** Facade class holding the top-level declarations of a Kotlin file. */
    fun facade(sourceFileName: String?, qualifiedName: String): String {
        val file = sourceFileName ?: throw BindingException(
            "The registry has no source file for top-level '$qualifiedName', regenerate it with this frontend"
        )
        val mangled = file.map { if (it.isLetterOrDigit() || it == '_') it else '_' }.joinToString("")
        return framework + mangled.replaceFirstChar { it.uppercase() } + "Kt"
    }

    /** Expression of the shared instance of an object or companion object. */
    fun shared(declaration: TypeDeclaration) = "${className(declaration)}.shared"

    val handles = "${className(Runtime.HANDLES, Runtime.PACKAGE)}.shared"

    /** Name of a method, with the `do` prefix Kotlin/Native adds to Objective-C family names. */
    fun method(name: String, hasParameters: Boolean): String {
        val family = familyPrefixes.firstOrNull { prefix ->
            name.startsWith(prefix) && name.getOrNull(prefix.length)?.isLowerCase() != true
        }
        return when {
            family != null -> "do" + name.replaceFirstChar { it.uppercase() }
            !hasParameters && name in reservedMethods -> "${name}_"
            else -> name
        }
    }

    /** Getter of a property, mangled when it clashes with an `NSObject` member. */
    fun getter(name: String) = if (name in reservedMethods) "${name}_" else name

    fun setter(name: String) = "set" + getter(name).replaceFirstChar { it.uppercase() }

    /**
     * Message send to a method. [arguments] are the Kotlin parameter names with their values; a
     * receiver is passed first without label, and a completion handler last.
     */
    fun send(
        target: String,
        name: String,
        receiver: String?,
        arguments: List<Pair<String, String>>,
        completion: String? = null,
    ): String {
        val hasParameters = receiver != null || arguments.isNotEmpty() || completion != null
        val method = method(name, hasParameters)
        val parts = mutableListOf<Pair<String, String>>()
        receiver?.let { parts += method to it }
        arguments.forEachIndexed { index, (label, value) ->
            parts += if (index == 0 && receiver == null) method + label.replaceFirstChar { it.uppercase() } to value else label to value
        }
        completion?.let {
            parts += if (parts.isEmpty()) "${method}WithCompletionHandler" to it else "completionHandler" to it
        }
        if (parts.isEmpty()) return "[$target $method]"
        return "[$target ${parts.joinToString(" ") { (label, value) -> "$label:$value" }}]"
    }

    /** Constructor call of a class with Kotlin parameter names and values. */
    fun construct(declaration: TypeDeclaration, arguments: List<Pair<String, String>>): String {
        val type = className(declaration)
        if (arguments.isEmpty()) return "[[$type alloc] init]"
        val parts = arguments.mapIndexed { index, (label, value) ->
            (if (index == 0) "initWith" + label.replaceFirstChar { it.uppercase() } else label) + ":" + value
        }
        return "[[$type alloc] ${parts.joinToString(" ")}]"
    }

    private companion object {
        val familyPrefixes = listOf("alloc", "copy", "mutableCopy", "new", "init")
        val reservedMethods = setOf(
            "autorelease", "class", "debugDescription", "description", "hash", "isProxy", "release", "retain",
            "retainCount", "self", "superclass", "zone",
        )
    }
}
