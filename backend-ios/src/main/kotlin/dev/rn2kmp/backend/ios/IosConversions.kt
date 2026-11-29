package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.bindings.BindingException
import dev.rn2kmp.ir.bindings.Bindings
import dev.rn2kmp.ir.bindings.Shape
import dev.rn2kmp.ir.types.CollectionKind
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/**
 * Converts between Kotlin/Native Objective-C values and their JavaScript form on iOS.
 *
 * The JavaScript form is a Foundation object: `NSNumber`, `NSString`, `NSDictionary`, `NSArray`,
 * and `NSNull` (or `nil`) for null. Expressions use clang statement expressions, so nested
 * conversions stay single expressions.
 *
 * Kotlin/Native passes non-null primitives unboxed, and boxes them (`<Framework>Int`, ...) when
 * nullable, in collections or in lambdas. [boxed] selects the boxed form.
 */
/** [framework] is the Objective-C prefix of the framework, which Kotlin/Native derives from its name. */
internal class IosConversions(val bindings: Bindings, val names: ObjcNames, val framework: String) {
    /** Objective-C type of a Kotlin type in the framework header. */
    fun type(type: Type, boxed: Boolean = false): String = when (val shape = bindings.shape(type)) {
        is Shape.Primitive -> if (boxed) boxedType(shape.kind) else primitiveType(shape.kind)
        is Shape.Nullable -> type(shape.innerType, boxed = true)
        is Shape.Array -> when (shape.kind) {
            CollectionKind.LIST -> "NSArray *"
            CollectionKind.MUTABLE_LIST -> "NSMutableArray *"
            CollectionKind.SET -> "NSSet *"
            CollectionKind.MUTABLE_SET -> "${framework}MutableSet *"
            else -> "${framework}KotlinArray *"
        }

        is Shape.Dictionary -> if (shape.kind == CollectionKind.MUTABLE_MAP) "${framework}MutableDictionary *" else "NSDictionary *"
        is Shape.Value -> names.reference(shape.declaration)
        is Shape.Enum -> names.reference(shape.declaration)
        is Shape.Reference -> names.reference(shape.declaration)
        Shape.Void -> "void"
    }

    /** Objective-C block type of a Kotlin lambda returning Unit. Its parameters are always boxed. */
    fun blockType(function: Type.Function): String =
        "void (^)(${function.parameters.joinToString(", ") { type(it, boxed = true) }.ifEmpty { "void" }})"

    private fun primitiveType(kind: PrimitiveKind) = when (kind) {
        PrimitiveKind.BOOLEAN -> "BOOL"
        PrimitiveKind.BYTE -> "int8_t"
        PrimitiveKind.SHORT -> "int16_t"
        PrimitiveKind.INT -> "int32_t"
        PrimitiveKind.LONG -> "int64_t"
        PrimitiveKind.FLOAT -> "float"
        PrimitiveKind.DOUBLE -> "double"
        PrimitiveKind.CHAR -> "unichar"
        PrimitiveKind.STRING -> "NSString *"
        PrimitiveKind.UBYTE -> "uint8_t"
        PrimitiveKind.USHORT -> "uint16_t"
        PrimitiveKind.UINT -> "uint32_t"
        PrimitiveKind.ULONG -> "uint64_t"
    }

    private fun boxedType(kind: PrimitiveKind) = when (kind) {
        PrimitiveKind.STRING -> "NSString *"
        PrimitiveKind.CHAR -> throw boxedChar()
        else -> "$framework${boxedName(kind)} *"
    }

    private fun boxedName(kind: PrimitiveKind) = when (kind) {
        PrimitiveKind.BOOLEAN -> "Boolean"
        PrimitiveKind.BYTE -> "Byte"
        PrimitiveKind.SHORT -> "Short"
        PrimitiveKind.INT -> "Int"
        PrimitiveKind.LONG -> "Long"
        PrimitiveKind.FLOAT -> "Float"
        PrimitiveKind.DOUBLE -> "Double"
        PrimitiveKind.UBYTE -> "UByte"
        PrimitiveKind.USHORT -> "UShort"
        PrimitiveKind.UINT -> "UInt"
        PrimitiveKind.ULONG -> "ULong"
        else -> throw boxedChar()
    }

    /** `NSNumber` accessor and boxing factory suffix of a numeric kind. */
    private fun numberAccessor(kind: PrimitiveKind) = when (kind) {
        PrimitiveKind.BOOLEAN -> "boolValue" to "Bool"
        PrimitiveKind.BYTE -> "charValue" to "Char"
        PrimitiveKind.SHORT -> "shortValue" to "Short"
        PrimitiveKind.INT -> "intValue" to "Int"
        PrimitiveKind.LONG -> "longLongValue" to "LongLong"
        PrimitiveKind.FLOAT -> "floatValue" to "Float"
        PrimitiveKind.DOUBLE -> "doubleValue" to "Double"
        PrimitiveKind.UBYTE -> "unsignedCharValue" to "UnsignedChar"
        PrimitiveKind.USHORT -> "unsignedShortValue" to "UnsignedShort"
        PrimitiveKind.UINT -> "unsignedIntValue" to "UnsignedInt"
        PrimitiveKind.ULONG -> "unsignedLongLongValue" to "UnsignedLongLong"
        else -> throw BindingException("$kind is not a number")
    }

    private fun boxedChar() = BindingException(
        "Kotlin/Native boxes nullable Char and Char in collections or lambdas as opaque objects, " +
                "they cannot cross the iOS bridge (use String instead)"
    )

    /** Objective-C expression converting [expression] (JavaScript form, `id`) to a Kotlin value. */
    fun fromJs(type: Type, expression: String, boxed: Boolean = false, depth: Int = 0): String {
        val v = "v$depth"
        return when (val shape = bindings.shape(type)) {
            is Shape.Primitive -> when (shape.kind) {
                PrimitiveKind.STRING -> "((NSString *)$expression)"
                PrimitiveKind.CHAR -> if (boxed) throw boxedChar() else "[(NSString *)$expression characterAtIndex:0]"
                else -> {
                    val (accessor, factory) = numberAccessor(shape.kind)
                    val value = "[(NSNumber *)$expression $accessor]"
                    if (boxed) "[$framework${boxedName(shape.kind)} numberWith$factory:$value]" else value
                }
            }

            is Shape.Nullable ->
                "({ id $v = $expression; rn2kmpIsNull($v) ? nil : ${fromJs(shape.innerType, v, true, depth + 1)}; })"

            is Shape.Array -> {
                val e = "e$depth"
                val element = "rn2kmpOrNull(${fromJs(shape.elementType, e, true, depth + 1)})"
                when (shape.kind) {
                    CollectionKind.ARRAY -> {
                        val items = "a$depth"
                        "({ NSMutableArray *$items = [NSMutableArray array]; for (id $e in (NSArray *)$expression) " +
                                "[$items addObject:$element]; [${framework}KotlinArray arrayWithSize:(int32_t)$items.count " +
                                "init:^id _Nullable(${framework}Int *i) { id item = $items[i.intValue]; return rn2kmpIsNull(item) ? nil : item; }]; })"
                    }

                    else -> {
                        val result = when (shape.kind) {
                            CollectionKind.SET -> "[NSMutableSet set]"
                            CollectionKind.MUTABLE_SET -> "[[${framework}MutableSet alloc] init]"
                            else -> "[NSMutableArray array]"
                        }
                        val collection =
                            if (shape.kind == CollectionKind.MUTABLE_SET) "${framework}MutableSet" else if (shape.kind == CollectionKind.SET) "NSMutableSet" else "NSMutableArray"
                        "({ $collection *$v = $result; for (id $e in (NSArray *)$expression) [$v addObject:$element]; $v; })"
                    }
                }
            }

            is Shape.Dictionary -> {
                val k = "k$depth"
                val dictionary =
                    if (shape.kind == CollectionKind.MUTABLE_MAP) "${framework}MutableDictionary" else "NSMutableDictionary"
                val source = "d$depth"
                "({ NSDictionary *$source = (NSDictionary *)$expression; $dictionary *$v = [[$dictionary alloc] init]; " +
                        "for (NSString *$k in $source) $v[$k] = rn2kmpOrNull(${
                            fromJs(
                                shape.valueType,
                                "$source[$k]",
                                true,
                                depth + 1
                            )
                        }); $v; })"
            }

            is Shape.Value -> "${functionName("FromJs", shape.declaration)}($expression)"
            is Shape.Enum -> "${functionName("FromJs", shape.declaration)}($expression)"
            is Shape.Reference -> when (shape.declaration) {
                is TypeDeclaration.SingletonType -> names.shared(shape.declaration)
                else -> "((${names.reference(shape.declaration)})[${names.handles} getHandle:(NSString *)$expression])"
            }

            Shape.Void -> "nil"
        }
    }

    /**
     * Objective-C expression converting a Kotlin value to its JavaScript form (`id`, `nil` for null).
     * Booleans and numbers are reboxed so React Native reads booleans as booleans.
     */
    fun toJs(type: Type, expression: String, boxed: Boolean = false, depth: Int = 0): String {
        val v = "v$depth"
        return when (val shape = bindings.shape(type)) {
            is Shape.Primitive -> when (shape.kind) {
                PrimitiveKind.STRING -> expression
                PrimitiveKind.CHAR -> if (boxed) throw boxedChar() else "({ unichar $v = $expression; [NSString stringWithCharacters:&$v length:1]; })"
                PrimitiveKind.BOOLEAN -> if (boxed) "@([(NSNumber *)$expression boolValue])" else "@((BOOL)$expression)"
                else -> if (boxed) "@([(NSNumber *)$expression doubleValue])" else "@((double)$expression)"
            }

            is Shape.Nullable ->
                "({ id $v = $expression; rn2kmpIsNull($v) ? nil : ${toJs(shape.innerType, v, true, depth + 1)}; })"

            is Shape.Array -> {
                val e = "e$depth"
                val element = "rn2kmpOrNull(${toJs(shape.elementType, e, true, depth + 1)})"
                if (shape.kind == CollectionKind.ARRAY) {
                    val source = "a$depth"
                    "({ ${framework}KotlinArray *$source = $expression; NSMutableArray *$v = [NSMutableArray array]; " +
                            "for (int32_t i$depth = 0; i$depth < $source.size; i$depth++) { id $e = [$source getIndex:i$depth]; [$v addObject:$element]; } $v; })"
                } else {
                    "({ NSMutableArray *$v = [NSMutableArray array]; for (id $e in (id<NSFastEnumeration>)$expression) [$v addObject:$element]; $v; })"
                }
            }

            is Shape.Dictionary -> {
                val k = "k$depth"
                val source = "d$depth"
                "({ NSDictionary *$source = $expression; NSMutableDictionary *$v = [NSMutableDictionary dictionary]; " +
                        "for (NSString *$k in $source) $v[$k] = rn2kmpOrNull(${
                            toJs(
                                shape.valueType,
                                "$source[$k]",
                                true,
                                depth + 1
                            )
                        }); $v; })"
            }

            is Shape.Value -> "${functionName("ToJs", shape.declaration)}($expression)"
            is Shape.Enum -> "${functionName("ToJs", shape.declaration)}($expression)"
            is Shape.Reference -> when (shape.declaration) {
                // Singletons are resolved without a handle.
                is TypeDeclaration.SingletonType -> "@\"\""
                else -> "[${names.handles} addValue:$expression]"
            }

            Shape.Void -> "nil"
        }
    }

    /** Declarations and definitions of the converters of every value type and enum. */
    fun converters(): String = buildString {
        val enums = bindings.module.enums
        val values = bindings.module.valueTypes
        enums.forEach {
            val type = names.reference(it)
            appendLine("static $type rn2kmpFromJs_${id(it)}(id value);")
            appendLine("static NSString *rn2kmpToJs_${id(it)}($type value);")
        }
        values.forEach {
            val type = names.reference(it)
            appendLine("static $type rn2kmpFromJs_${id(it)}(id value);")
            appendLine("static NSDictionary *rn2kmpToJs_${id(it)}($type value);")
        }
        enums.forEach { enum ->
            val type = names.reference(enum)
            appendLine()
            appendLine("static $type rn2kmpFromJs_${id(enum)}(id value)")
            appendLine("{")
            appendLine("  NSString *name = (NSString *)value;")
            enum.entries.forEach {
                appendLine(
                    "  if ([name isEqualToString:${it.exportedName.objcString()}]) return rn2kmpEnumEntry(${
                        names.className(
                            enum
                        )
                    }.entries, ${it.kotlinName.objcString()});"
                )
            }
            appendLine("  @throw [NSException exceptionWithName:NSInvalidArgumentException reason:[NSString stringWithFormat:@\"Unknown ${enum.exportedName} entry '%@'\", name] userInfo:nil];")
            appendLine("}")
            appendLine()
            appendLine("static NSString *rn2kmpToJs_${id(enum)}($type value)")
            appendLine("{")
            appendLine("  NSString *name = value.name;")
            enum.entries.forEach {
                appendLine("  if ([name isEqualToString:${it.kotlinName.objcString()}]) return ${it.exportedName.objcString()};")
            }
            appendLine("  return name;")
            appendLine("}")
        }
        values.forEach { value ->
            val type = names.reference(value)
            val fields = value.fields.associateBy { it.kotlinName }
            val bound = value.construction.fieldBindings.associateBy { it.parameterName }
            appendLine()
            appendLine("static $type rn2kmpFromJs_${id(value)}(id value)")
            appendLine("{")
            appendLine("  NSDictionary *map = (NSDictionary *)value;")
            val arguments = value.construction.constructor.parameters.map { parameter ->
                val field = bound[parameter.kotlinName]?.let { fields.getValue(it.fieldName) }
                    ?: throw BindingException("Constructor parameter '${parameter.kotlinName}' of '${value.identity.qualifiedName}' has no field")
                parameter.kotlinName to fromJs(field.type, "map[${field.exportedName.objcString()}]")
            }
            appendLine("  return ${names.construct(value, arguments)};")
            appendLine("}")
            appendLine()
            appendLine("static NSDictionary *rn2kmpToJs_${id(value)}($type value)")
            appendLine("{")
            appendLine("  NSMutableDictionary *map = [NSMutableDictionary dictionary];")
            value.fields.forEach {
                appendLine(
                    "  map[${it.exportedName.objcString()}] = rn2kmpOrNull(${
                        toJs(
                            it.type,
                            "[value ${names.getter(it.kotlinName)}]"
                        )
                    });"
                )
            }
            appendLine("  return map;")
            appendLine("}")
        }
    }

    private fun id(declaration: TypeDeclaration) = declaration.identity.qualifiedName.replace('.', '_')

    fun functionName(prefix: String, declaration: TypeDeclaration) = "rn2kmp${prefix}_${id(declaration)}"

    companion object {
        /** Helpers shared by the generated Objective-C++ files. */
        fun runtime(framework: String, hasEnums: Boolean) = RUNTIME.trimIndent() +
                if (hasEnums) "\n\n" + ENUM_ENTRY.trim().replace("FRAMEWORK", framework) else ""

        private const val RUNTIME = """
            static inline BOOL rn2kmpIsNull(id value)
            {
              return value == nil || value == (id)kCFNull;
            }

            static inline id rn2kmpOrNull(id value)
            {
              return value ?: (id)kCFNull;
            }

            /**
             * Codegen structs only wrap the `NSDictionary` they read, and expose no way to tell a null
             * argument apart. The dictionary itself is read instead, and converted like any other value.
             */
            template <typename T>
            static inline NSDictionary *rn2kmpDictionary(const T &value)
            {
              static_assert(sizeof(T) == sizeof(NSDictionary *), "Unexpected codegen struct layout");
              return *reinterpret_cast<NSDictionary *__unsafe_unretained const *>(&value);
            }
        """

        private const val ENUM_ENTRY = """
static inline id rn2kmpEnumEntry(NSArray *entries, NSString *name)
{
  for (FRAMEWORKKotlinEnum *entry in entries) {
    if ([entry.name isEqualToString:name]) return entry;
  }
  return nil;
}
"""
    }
}

internal fun String.objcString() = "@\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""

internal const val OBJC_HEADER =
    "// This file is generated by rn2kmp. Do not edit it: changes are lost on the next generation."
