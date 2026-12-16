package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.backends.moduleClassName
import dev.rn2kmp.ir.bindings.*
import dev.rn2kmp.ir.callables.CallableOwner
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/**
 * Generates the iOS TurboModule, which implements the codegen protocol by calling the Kotlin
 * framework through its Objective-C export, and the conversion header shared with the views.
 */
class ModuleGenerator : Backend<IosBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: IosBackendConfiguration,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val prefix = configuration.objcPrefix
        val conversions = IosConversions(bindings, ObjcNames(bindings, prefix), prefix)
        val className = configuration.common.moduleClassName
        return listOf(
            GeneratedFile(
                "ios/Rn2KmpConversions.h",
                conversionsHeader(bindings, conversions, configuration.frameworkName),
                FileDestination.REACT_NATIVE_PACKAGE
            ),
            GeneratedFile("ios/$className.h", header(configuration), FileDestination.REACT_NATIVE_PACKAGE),
            GeneratedFile(
                "ios/$className.mm",
                implementation(bindings, conversions, configuration),
                FileDestination.REACT_NATIVE_PACKAGE
            ),
        )
    }

    private fun conversionsHeader(bindings: Bindings, conversions: IosConversions, framework: String) = buildString {
        appendLine(OBJC_HEADER)
        appendLine("#pragma once")
        appendLine()
        appendLine("#import <Foundation/Foundation.h>")
        appendLine("#import <$framework/$framework.h>")
        appendLine()
        appendLine("#pragma clang diagnostic push")
        appendLine("#pragma clang diagnostic ignored \"-Wunused-function\"")
        appendLine("#pragma clang diagnostic ignored \"-Wgnu-statement-expression\"")
        appendLine()
        appendLine(IosConversions.runtime(conversions.framework, hasEnums = bindings.module.enums.isNotEmpty()))
        appendLine()
        append(conversions.converters())
        appendLine()
        appendLine("#pragma clang diagnostic pop")
    }

    private fun header(configuration: IosBackendConfiguration) = """
        |$OBJC_HEADER
        |#import <Foundation/Foundation.h>
        |#import <React/RCTBridgeModule.h>
        |#import <${configuration.common.codegenName}/${configuration.common.codegenName}.h>
        |
        |@interface ${configuration.common.moduleClassName} : ${configuration.common.moduleName}SpecBase <${configuration.common.moduleName}Spec>
        |@end
        |""".trimMargin()

    private fun implementation(
        bindings: Bindings,
        conversions: IosConversions,
        configuration: IosBackendConfiguration,
    ): String {
        val common = configuration.common
        val hasFlows = bindings.module.methods.any { it.target is MethodTarget.ObserveFlow }
        val writer = MethodWriter(bindings, conversions, common.moduleName, common.moduleClassName, hasFlows)
        return buildString {
            appendLine(OBJC_HEADER)
            appendLine("#import \"${common.moduleClassName}.h\"")
            appendLine("#import \"Rn2KmpConversions.h\"")
            appendLine()
            appendLine("#pragma clang diagnostic ignored \"-Wgnu-statement-expression\"")
            appendLine()
            val subscriptionsClass = conversions.names.className(Runtime.FLOWS, Runtime.PACKAGE)
            if (hasFlows) {
                appendLine("@implementation ${common.moduleClassName} {")
                appendLine("  $subscriptionsClass *_flowSubscriptions;")
                appendLine("}")
            } else {
                appendLine("@implementation ${common.moduleClassName}")
            }
            appendLine()
            appendLine("RCT_EXPORT_MODULE(${common.moduleName})")
            if (hasFlows) {
                appendLine()
                appendLine("- (instancetype)init")
                appendLine("{")
                appendLine("  self = [super init];")
                appendLine("  if (self) _flowSubscriptions = [[$subscriptionsClass alloc] init];")
                appendLine("  return self;")
                appendLine("}")
                appendLine()
                appendLine("- (void)invalidate")
                appendLine("{")
                appendLine("  [_flowSubscriptions invalidate];")
                appendLine("}")
            }
            bindings.module.methods.forEach {
                appendLine()
                append(writer.method(it))
            }
            appendLine()
            appendLine("- (std::shared_ptr<facebook::react::TurboModule>)getTurboModule:")
            appendLine("    (const facebook::react::ObjCTurboModule::InitParams &)params")
            appendLine("{")
            appendLine("  return std::make_shared<facebook::react::${common.moduleName}SpecJSI>(params);")
            appendLine("}")
            appendLine()
            appendLine("@end")
        }
    }
}

/** Writes the Objective-C methods implementing the codegen protocol. */
private class MethodWriter(
    private val bindings: Bindings,
    private val conversions: IosConversions,
    private val moduleName: String,
    private val className: String,
    private val hasFlows: Boolean,
) {
    private val names = conversions.names

    fun method(method: ModuleMethod): String = buildString {
        // Local names differ from the codegen labels, which can shadow Objective-C types such as `id`.
        val parts = method.parameters.mapIndexed { index, parameter ->
            Triple(parameter.name, "(${transportType(parameter)})", "arg$index")
        }.toMutableList()
        if (method.isAsync) {
            parts += Triple("resolve", "(RCTPromiseResolveBlock)", "resolve")
            parts += Triple("reject", "(RCTPromiseRejectBlock)", "reject")
        }
        val returnType = when {
            method.isAsync -> "void"
            method.returnType == Type.Unit || method.returnType == Type.Nothing -> "NSNumber *"
            else -> returnTransportType(method.returnType)
        }
        val selector = if (parts.isEmpty()) method.name else parts.mapIndexed { index, (label, type, local) ->
            (if (index == 0) method.name else label) + ":$type$local"
        }.joinToString(" ")
        appendLine("- ($returnType)$selector")
        appendLine("{")
        method.parameters.forEachIndexed { index, parameter ->
            appendLine("  id js$index = ${jsValue(parameter, "arg$index")};")
        }
        if (method.isAsync) {
            // Kotlin/Native requires suspending functions to be called from the main thread.
            appendLine("  dispatch_async(dispatch_get_main_queue(), ^{")
            appendLine("    ${call(method, completion = completion(method))};")
            appendLine("  });")
        } else if (method.returnType == Type.Unit || method.returnType == Type.Nothing || method.target is MethodTarget.Set) {
            if (hasFlows && method.target == MethodTarget.Release) {
                appendLine("  [_flowSubscriptions releaseOwnerHandle:(NSString *)js0];")
            }
            if (method.target is MethodTarget.ObserveFlow) appendLine("  __weak $className *weakSelf = self;")
            appendLine("  ${call(method)};")
            appendLine("  return @YES;")
        } else {
            appendLine("  return ${conversions.toJs(method.returnType, call(method))};")
        }
        appendLine("}")
    }

    private fun completion(method: ModuleMethod): String {
        val error = "if (error != nil) { reject(@\"rn2kmp\", error.localizedDescription, error); return; }"
        return if (method.returnType == Type.Unit || method.returnType == Type.Nothing) {
            "^(NSError * _Nullable error) { $error resolve(nil); }"
        } else {
            val type = conversions.type(method.returnType, boxed = true).nullable()
            "^($type result, NSError * _Nullable error) { $error resolve(${
                conversions.toJs(
                    method.returnType,
                    "result",
                    boxed = true
                )
            }); }"
        }
    }

    private fun call(method: ModuleMethod, completion: String? = null): String = when (val target = method.target) {
        is MethodTarget.Call -> {
            val callable = target.callable
            val receiver = receiver(method)
            val arguments = method.parameters.mapIndexedNotNull { index, parameter -> argument(parameter, index) }
            names.send(
                dispatch(
                    callable.owner,
                    callable.sourceFileName,
                    callable.identity.qualifiedName,
                    method,
                    target.owner
                ), callable.identity.kotlinName, receiver, arguments, completion
            )
        }

        is MethodTarget.Construct -> names.construct(
            target.type,
            method.parameters.mapIndexedNotNull { index, parameter -> argument(parameter, index) },
        )

        is MethodTarget.Get -> {
            val property = target.property
            if (property.extensionReceiver != null) throw unsupportedExtensionProperty(property.identity.qualifiedName)
            "[${
                dispatch(
                    property.owner,
                    property.sourceFileName,
                    property.identity.qualifiedName,
                    method,
                    target.owner
                )
            } ${names.getter(property.identity.kotlinName)}]"
        }

        is MethodTarget.Set -> {
            val property = target.property
            if (property.extensionReceiver != null) throw unsupportedExtensionProperty(property.identity.qualifiedName)
            val value = method.parameters.last() as BridgeParameter.Value
            val index = method.parameters.lastIndex
            "[${
                dispatch(
                    property.owner,
                    property.sourceFileName,
                    property.identity.qualifiedName,
                    method,
                    target.owner
                )
            } ${names.setter(property.identity.kotlinName)}:${conversions.fromJs(value.type, "js$index")}]"
        }

        is MethodTarget.ObserveFlow -> observeFlow(method, target)
        MethodTarget.StopFlow -> "[_flowSubscriptions stopId:(NSString *)js0]"
        MethodTarget.Release -> "[${names.handles} removeHandle:(NSString *)js0]"
    }

    private fun observeFlow(method: ModuleMethod, target: MethodTarget.ObserveFlow): String {
        val callable = target.flow.callable
        val dispatchTarget = dispatch(
            callable.owner,
            callable.sourceFileName,
            callable.identity.qualifiedName,
            method,
            target.owner,
        )
        val flow = if (target.flow.isProperty) {
            "[$dispatchTarget ${names.getter(callable.identity.kotlinName)}]"
        } else {
            val arguments = method.parameters.mapIndexedNotNull { index, parameter -> argument(parameter, index) }
            names.send(dispatchTarget, callable.identity.kotlinName, receiver(method), arguments)
        }
        val ownerHandleIndex = method.parameters.indexOfFirst { it is BridgeParameter.Instance }
        val ownerHandle = if (ownerHandleIndex >= 0) "(NSString *)js$ownerHandleIndex" else "nil"
        val field = target.emitter.fields.single()
        val boxedValue = "(${conversions.type(field.type, boxed = true)})value"
        val payload = conversions.toJs(field.type, boxedValue, boxed = true)
        val emit = "emit" + target.emitter.name.replaceFirstChar { it.uppercase() }
        return "[_flowSubscriptions observeId:(NSString *)js0 ownerHandle:$ownerHandle flow:$flow " +
            "emit:^(id _Nullable value) { [weakSelf $emit:@{@\"callbackId\": js0, " +
            "${field.name.objcString()}: rn2kmpOrNull($payload)}]; }]"
    }

    private fun unsupportedExtensionProperty(name: String) =
        BindingException("Extension property '$name' cannot be exported to iOS, use an extension function")

    /** Target of a message: the file facade, the shared object, or the instance. */
    private fun dispatch(
        owner: CallableOwner,
        sourceFileName: String?,
        qualifiedName: String,
        method: ModuleMethod,
        declaration: TypeDeclaration?,
    ): String = when (owner) {
        CallableOwner.TopLevel -> names.facade(sourceFileName, qualifiedName)
        is CallableOwner.Object -> names.shared(bindings.declaration(owner.typeId))
        is CallableOwner.Companion -> names.shared(bindings.declaration(owner.typeId))
        is CallableOwner.Instance -> {
            val index = method.parameters.indexOfFirst { it is BridgeParameter.Instance }
            val instance = method.parameters[index] as BridgeParameter.Instance
            conversions.fromJs(Type.Declared(instance.declaration.identity.id), "js$index")
        }
    }

    private fun receiver(method: ModuleMethod): String? {
        val index = method.parameters.indexOfFirst { it is BridgeParameter.Receiver }
        if (index < 0) return null
        return conversions.fromJs((method.parameters[index] as BridgeParameter.Receiver).type, "js$index")
    }

    /** Kotlin parameter name and Objective-C value of a parameter, `null` for instances and receivers. */
    private fun argument(parameter: BridgeParameter, index: Int): Pair<String, String>? = when (parameter) {
        is BridgeParameter.Value -> parameter.kotlinName to if (parameter.isVararg) vararg(
            parameter,
            "js$index"
        ) else conversions.fromJs(parameter.type, "js$index")

        is BridgeParameter.Callback -> parameter.kotlinName to callback(parameter, "js$index")
        else -> null
    }

    /** Kotlin/Native passes varargs as Kotlin arrays, specialized for primitives. */
    private fun vararg(parameter: BridgeParameter.Value, expression: String): String {
        val element = (parameter.type as Type.Collection).arguments.single()
        val kind = (element as? Type.Primitive)?.kind
        if (kind == null || kind == PrimitiveKind.STRING) return conversions.fromJs(parameter.type, expression)
        val array = when (kind) {
            PrimitiveKind.BOOLEAN -> "Boolean"
            PrimitiveKind.BYTE -> "Byte"
            PrimitiveKind.SHORT -> "Short"
            PrimitiveKind.INT -> "Int"
            PrimitiveKind.LONG -> "Long"
            PrimitiveKind.FLOAT -> "Float"
            PrimitiveKind.DOUBLE -> "Double"
            PrimitiveKind.CHAR -> "Char"
            else -> throw BindingException("Unsigned varargs cannot be exported to iOS")
        }
        val type = "${conversions.framework}Kotlin${array}Array"
        return "({ NSArray *items = (NSArray *)$expression; $type *array = [$type arrayWithSize:(int32_t)items.count]; " +
                "for (NSUInteger i = 0; i < items.count; i++) [array setIndex:(int32_t)i value:${
                    conversions.fromJs(
                        element,
                        "items[i]"
                    )
                }]; array; })"
    }

    /** A Kotlin lambda emitting the callback event, or `nil` when JavaScript passed no callback. */
    private fun callback(parameter: BridgeParameter.Callback, expression: String): String {
        val function = parameter.function
        val block = conversions.blockType(function)
        val arguments =
            function.parameters.mapIndexed { index, type -> "${conversions.type(type, boxed = true)}p$index" }
        val payload = listOf("@\"callbackId\": callbackId") + parameter.emitter.fields.mapIndexed { index, field ->
            "${field.name.objcString()}: rn2kmpOrNull(${conversions.toJs(field.type, "p$index", boxed = true)})"
        }
        val emit = "emit" + parameter.emitter.name.replaceFirstChar { it.uppercase() }
        val literal = "^(${
            arguments.joinToString(", ").ifEmpty { "void" }
        }) { [weakSelf $emit:@{${payload.joinToString(", ")}}]; }"
        return "({ NSString *callbackId = (NSString *)$expression; __weak $className *weakSelf = self; " +
                "rn2kmpIsNull(callbackId) ? ($block)nil : ($block)[$literal copy]; })"
    }

    /** Reads a codegen argument as the JavaScript form expected by the converters. */
    private fun jsValue(parameter: BridgeParameter, local: String): String = when (transport(parameter)) {
        Transport.DOUBLE, Transport.BOOL -> "@($local)"
        Transport.STRUCT -> "rn2kmpDictionary($local)"
        else -> local
    }

    private enum class Transport { DOUBLE, BOOL, NUMBER, STRING, STRUCT, ARRAY, DICTIONARY }

    private fun transport(parameter: BridgeParameter): Transport = when (parameter) {
        is BridgeParameter.Instance -> transport(Type.Declared(parameter.declaration.identity.id))
        is BridgeParameter.Receiver -> transport(parameter.type)
        is BridgeParameter.Value -> transport(parameter.type)
        is BridgeParameter.Callback, is BridgeParameter.Handle -> Transport.STRING
    }

    private fun transport(type: Type): Transport = when (val shape = bindings.shape(type)) {
        is Shape.Primitive -> when (shape.kind) {
            PrimitiveKind.BOOLEAN -> Transport.BOOL
            PrimitiveKind.STRING, PrimitiveKind.CHAR -> Transport.STRING
            else -> Transport.DOUBLE
        }

        is Shape.Nullable -> when (val inner = transport(shape.innerType)) {
            Transport.DOUBLE, Transport.BOOL -> Transport.NUMBER
            else -> inner
        }

        is Shape.Enum, is Shape.Reference -> Transport.STRING
        is Shape.Value -> Transport.STRUCT
        is Shape.Array -> Transport.ARRAY
        is Shape.Dictionary -> Transport.DICTIONARY
        Shape.Void -> Transport.STRING
    }

    private fun transportType(parameter: BridgeParameter): String = when (transport(parameter)) {
        Transport.DOUBLE -> "double"
        Transport.BOOL -> "BOOL"
        Transport.NUMBER -> "NSNumber *"
        Transport.STRING -> "NSString *"
        Transport.ARRAY -> "NSArray *"
        Transport.DICTIONARY -> "NSDictionary *"
        Transport.STRUCT -> {
            val type = when (parameter) {
                is BridgeParameter.Instance -> Type.Declared(parameter.declaration.identity.id)
                is BridgeParameter.Receiver -> parameter.type
                is BridgeParameter.Value -> parameter.type
                else -> error("Unexpected struct parameter")
            }
            val shape = bindings.shape(type).let { if (it is Shape.Nullable) it.inner else it } as Shape.Value
            "JS::$moduleName::${shape.declaration.exportedName} &"
        }
    }

    private fun returnTransportType(type: Type): String = when (transport(type)) {
        Transport.STRING -> "NSString *"
        Transport.ARRAY -> "NSArray *"
        Transport.STRUCT, Transport.DICTIONARY -> "NSDictionary *"
        else -> "NSNumber *"
    }
}

/** Adds the `_Nullable` qualifier to an Objective-C object type. */
internal fun String.nullable(): String = "$this _Nullable"
