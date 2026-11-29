package dev.rn2kmp.backend.ios

import dev.rn2kmp.ir.backends.Backend
import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile
import dev.rn2kmp.ir.backends.componentClassName
import dev.rn2kmp.ir.bindings.*
import dev.rn2kmp.ir.registry.Registry
import dev.rn2kmp.ir.types.PrimitiveKind
import dev.rn2kmp.ir.types.Type
import dev.rn2kmp.ir.types.TypeDeclaration

/**
 * Generates, for each component, the Compose view host in the KMP iOS source set and the Fabric
 * component view embedding its view controller.
 */
class ComponentGenerator : Backend<IosBackendConfiguration> {
    override fun generate(
        registry: Registry,
        configuration: IosBackendConfiguration,
    ): List<GeneratedFile> {
        val bindings = Bindings.from(registry)
        val framework = configuration.frameworkName
        val conversions = IosConversions(bindings, ObjcNames(bindings, framework), framework)
        return bindings.components.flatMap { component ->
            val className = configuration.common.componentClassName(component.name)
            listOf(
                GeneratedFile(
                    relativePath = "${
                        component.callable.identity.packageName.replace(
                            '.',
                            '/'
                        )
                    }/${component.hostName()}.kt",
                    content = host(bindings, component),
                    destination = FileDestination.KMP_IOS_MAIN,
                ),
                GeneratedFile(
                    relativePath = "ios/$className.h",
                    content = header(className),
                    destination = FileDestination.REACT_NATIVE_PACKAGE,
                ),
                GeneratedFile(
                    relativePath = "ios/$className.mm",
                    content = view(bindings, conversions, component, className, configuration),
                    destination = FileDestination.REACT_NATIVE_PACKAGE,
                ),
            )
        }
    }

    private fun host(bindings: Bindings, component: ComponentBinding): String {
        val kotlin = KotlinCode(bindings)
        return buildString {
            appendLine(OBJC_HEADER)
            appendLine("@file:Suppress(\"UNCHECKED_CAST\")")
            appendLine()
            if (component.callable.identity.packageName.isNotEmpty()) {
                appendLine("package ${kotlin.qualified(component.callable.identity.packageName)}")
                appendLine()
            }
            appendLine("import androidx.compose.runtime.mutableStateOf")
            appendLine("import androidx.compose.ui.window.ComposeUIViewController")
            appendLine("import platform.UIKit.UIViewController")
            appendLine()
            appendLine("/** Hosts the `${component.callable.identity.qualifiedName}` composable in a React Native view. */")
            appendLine("class ${component.hostName()} {")
            component.props.forEach {
                appendLine("    private val ${it.kotlinName}State = mutableStateOf<Any?>(${Runtime.UNSET})")
            }
            component.events.forEach {
                val noop =
                    if (it.function.parameters.isEmpty()) "{}" else "{ ${it.function.parameters.joinToString(", ") { "_" }} -> }"
                appendLine("    var ${it.kotlinName}: ${kotlin.type(it.function)} = $noop")
            }
            appendLine()
            appendLine("    val viewController: UIViewController = ComposeUIViewController {")
            append(kotlin.composableCall(component, "        "))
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

    private fun header(className: String) = """
        |$OBJC_HEADER
        |#import <React/RCTViewComponentView.h>
        |
        |@interface $className : RCTViewComponentView
        |@end
        |""".trimMargin()

    private fun view(
        bindings: Bindings,
        conversions: IosConversions,
        component: ComponentBinding,
        className: String,
        configuration: IosBackendConfiguration,
    ): String {
        val names = conversions.names
        val framework = configuration.frameworkName
        val codegen = configuration.common.codegenName
        val name = component.name
        val host = names.className(component.callable.identity.packageName.let {
            if (it.isEmpty()) component.hostName() else "$it.${component.hostName()}"
        }, component.callable.identity.packageName)
        return buildString {
            appendLine(OBJC_HEADER)
            appendLine("#import \"$className.h\"")
            appendLine()
            appendLine("#import <$framework/$framework.h>")
            appendLine("#import <react/utils/FollyConvert.h>")
            appendLine()
            appendLine("#import <react/renderer/components/$codegen/ComponentDescriptors.h>")
            appendLine("#import <react/renderer/components/$codegen/EventEmitters.h>")
            appendLine("#import <react/renderer/components/$codegen/Props.h>")
            appendLine("#import <react/renderer/components/$codegen/RCTComponentViewHelpers.h>")
            appendLine()
            appendLine("#import \"Rn2KmpConversions.h\"")
            appendLine()
            appendLine("#pragma clang diagnostic ignored \"-Wgnu-statement-expression\"")
            appendLine()
            appendLine("using namespace facebook::react;")
            appendLine()
            appendLine("@interface $className () <RCT${name}ViewProtocol>")
            appendLine("@end")
            appendLine()
            appendLine("@implementation $className {")
            appendLine("  $host *_host;")
            appendLine("  UIViewController *_composeController;")
            appendLine("  BOOL _hasProps;")
            appendLine("}")
            appendLine()
            appendLine("+ (ComponentDescriptorProvider)componentDescriptorProvider")
            appendLine("{")
            appendLine("  return concreteComponentDescriptorProvider<${name}ComponentDescriptor>();")
            appendLine("}")
            appendLine()
            appendLine("- (instancetype)initWithFrame:(CGRect)frame")
            appendLine("{")
            appendLine("  if (self = [super initWithFrame:frame]) {")
            appendLine("    _props = std::make_shared<const ${name}Props>();")
            appendLine("    _host = [[$host alloc] init];")
            if (component.events.isNotEmpty()) appendLine("    __weak $className *weakSelf = self;")
            component.events.forEach { append(eventHandler(conversions, component, className, it)) }
            appendLine("    _composeController = _host.viewController;")
            appendLine("    _composeController.view.frame = self.bounds;")
            appendLine("    _composeController.view.autoresizingMask = UIViewAutoresizingFlexibleWidth | UIViewAutoresizingFlexibleHeight;")
            appendLine("    [self addSubview:_composeController.view];")
            appendLine("  }")
            appendLine("  return self;")
            appendLine("}")
            appendLine()
            appendLine("- (void)layoutSubviews")
            appendLine("{")
            appendLine("  [super layoutSubviews];")
            appendLine("  _composeController.view.frame = self.bounds;")
            appendLine("}")
            appendLine()
            appendLine("- (void)didMoveToWindow")
            appendLine("{")
            appendLine("  [super didMoveToWindow];")
            appendLine("  if (!self.window) {")
            appendLine("    return;")
            appendLine("  }")
            appendLine("  UIViewController *parent = nil;")
            appendLine("  for (UIResponder *responder = self.nextResponder; responder; responder = responder.nextResponder) {")
            appendLine("    if ([responder isKindOfClass:[UIViewController class]]) {")
            appendLine("      parent = (UIViewController *)responder;")
            appendLine("      break;")
            appendLine("    }")
            appendLine("  }")
            appendLine("  if (parent && _composeController.parentViewController != parent) {")
            appendLine("    [parent addChildViewController:_composeController];")
            appendLine("    [_composeController didMoveToParentViewController:parent];")
            appendLine("  }")
            appendLine("}")
            appendLine()
            appendLine("- (void)updateProps:(Props::Shared const &)props oldProps:(Props::Shared const &)oldProps")
            appendLine("{")
            appendLine("  const auto &previous = *std::static_pointer_cast<const ${name}Props>(_props);")
            appendLine("  const auto &next = *std::static_pointer_cast<const ${name}Props>(props);")
            appendLine("  // React Native sets every prop before the first update, and the host waits for all of them.")
            component.props.forEach { prop ->
                appendLine("  if (!_hasProps || previous.${prop.name} != next.${prop.name}) {")
                append(propUpdate(bindings, conversions, prop, "next.${prop.name}"))
                appendLine("  }")
            }
            appendLine("  _hasProps = YES;")
            appendLine("  [super updateProps:props oldProps:oldProps];")
            appendLine("}")
            appendLine()
            appendLine("@end")
        }
    }

    private fun propUpdate(bindings: Bindings, conversions: IosConversions, prop: PropBinding, value: String): String {
        val names = conversions.names
        val shape = bindings.shape(prop.type)
        val update = { expression: String ->
            "    ${
                names.send(
                    "_host",
                    "update${prop.kotlinName.replaceFirstChar { it.uppercase() }}",
                    null,
                    listOf("value" to expression)
                )
            };\n"
        }
        return when (bindings.fabricTransport(prop.type)) {
            FabricTransport.BOOLEAN -> update("(BOOL)$value")
            FabricTransport.INT32, FabricTransport.FLOAT, FabricTransport.DOUBLE ->
                update("(${conversions.type(prop.type)})$value")

            FabricTransport.STRING -> {
                val string = "[NSString stringWithUTF8String:$value.c_str()]"
                if ((shape as Shape.Primitive).kind == PrimitiveKind.CHAR) {
                    update("({ NSString *s = $string; s.length > 0 ? [s characterAtIndex:0] : (unichar)0; })")
                } else {
                    update(string)
                }
            }

            FabricTransport.ENUM -> update(
                conversions.fromJs(
                    prop.type,
                    "[NSString stringWithUTF8String:toString($value).c_str()]"
                )
            )

            FabricTransport.HANDLE -> {
                val reference = (if (shape is Shape.Nullable) shape.inner else shape) as Shape.Reference
                val handle = "[NSString stringWithUTF8String:$value.c_str()]"
                val resolved = when (reference.declaration) {
                    is TypeDeclaration.SingletonType -> names.shared(reference.declaration)
                    else -> conversions.fromJs(reference.type, "handle")
                }
                if (shape is Shape.Nullable) {
                    update("({ NSString *handle = $handle; handle.length == 0 ? nil : $resolved; })")
                } else {
                    update("({ NSString *handle = $handle; $resolved; })")
                }
            }

            FabricTransport.MIXED -> buildString {
                appendLine("    id js = convertFollyDynamicToId($value);")
                // A null value can only reach a non-null prop before JavaScript sets it.
                if (shape !is Shape.Nullable) appendLine("    if (!rn2kmpIsNull(js))")
                append(update(conversions.fromJs(prop.type, "js")))
            }
        }
    }

    private fun eventHandler(
        conversions: IosConversions,
        component: ComponentBinding,
        className: String,
        event: EventBinding,
    ): String = buildString {
        val parameters =
            event.function.parameters.mapIndexed { index, type -> "${conversions.type(type, boxed = true)}p$index" }
        val emitter = "${component.name}EventEmitter"
        val struct = "On" + event.name.removePrefix("on")
        appendLine("    _host.${event.kotlinName} = ^(${parameters.joinToString(", ").ifEmpty { "void" }}) {")
        appendLine("      $className *strongSelf = weakSelf;")
        appendLine("      if (strongSelf == nil || !strongSelf->_eventEmitter) {")
        appendLine("        return;")
        appendLine("      }")
        appendLine("      $emitter::$struct payload{};")
        event.fields.forEachIndexed { index, field ->
            appendLine("      payload.${field.name} = ${fieldValue(conversions, field.type, "p$index")};")
        }
        appendLine("      std::static_pointer_cast<const $emitter>(strongSelf->_eventEmitter)->${event.name}(payload);")
        appendLine("    };")
    }

    /** Fabric payload value of a boxed Kotlin lambda argument. */
    private fun fieldValue(conversions: IosConversions, type: Type, expression: String): String {
        val bindings = conversions.bindings
        return when (bindings.fabricTransport(type)) {
            FabricTransport.BOOLEAN -> "(bool)[$expression boolValue]"
            FabricTransport.INT32 -> "(int)[$expression intValue]"
            FabricTransport.FLOAT -> "(Float)[$expression floatValue]"
            FabricTransport.DOUBLE -> "[$expression doubleValue]"
            FabricTransport.STRING, FabricTransport.ENUM ->
                "std::string([(NSString *)${conversions.toJs(type, expression, boxed = true)} UTF8String] ?: \"\")"

            FabricTransport.HANDLE -> {
                val shape = bindings.shape(type)
                val reference = (if (shape is Shape.Nullable) shape.inner else shape) as Shape.Reference
                when {
                    reference.declaration is TypeDeclaration.SingletonType -> "std::string()"
                    shape is Shape.Nullable ->
                        "($expression == nil ? std::string() : std::string([[${conversions.names.handles} addValue:$expression] UTF8String]))"

                    else -> "std::string([[${conversions.names.handles} addValue:$expression] UTF8String])"
                }
            }

            FabricTransport.MIXED -> "convertIdToFollyDynamic(rn2kmpOrNull(${
                conversions.toJs(
                    type,
                    expression,
                    boxed = true
                )
            }))"
        }
    }
}

internal fun ComponentBinding.hostName() = "${name}Host"
