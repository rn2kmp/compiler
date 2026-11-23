# rn2kmp compiler

## KSP frontend

`frontend-ksp` is a JVM KSP processor. Its service-loaded provider emits
`rn2kmp/registry.json` under the KSP resources output directory once processing
rounds finish. Consumers can deserialize it with
`Json.decodeFromString<Registry>(json)` from `ir`. The current IR has no schema
version field. The processor takes no options.

### Exposure

- `@ReactNativeFunction` exports a public function or an eligible constructor.
  `@ReactNativeProperty` exports a public property. Function and property
  annotations can be used on members of otherwise unexported types. Reference
  and singleton types include only annotated methods and properties.
- `@ReactNativeClass` exports a class or interface by reference, or an object as
  a singleton. An exported concrete reference type also includes its public
  primary constructor, if present. Annotate secondary constructors to expose
  them and give them distinct names when needed.
- `@ReactNativeType` exports a class by value or an enum by its entries. A value
  type needs a public primary constructor whose parameters are public `val` or
  `var` properties. Constructor bindings use Kotlin field names. Fields can be
  renamed on the exported surface using `@ReactNativeProperty`. Additional
  annotated value-type properties and enum members use the registry's
  owner-aware callable lists.
- An unannotated dependency is still available by ID. Data classes and value
  classes default to value representation, and ordinary classes and interfaces
  default to reference representation. Annotating a data class with
  `@ReactNativeClass` overrides that default. Dependencies carry
  `isExported = false` unless they were explicitly exported in the compilation.
- `@ReactNativeComponent` requires a public `androidx.compose.runtime.Composable`
  function returning `Unit`. Top-level and singleton methods are supported.
  Ordinary parameters are props. Non-suspending, receiverless callbacks that
  return `Unit` are events. Compose `Modifier` and composable slots must have
  Kotlin defaults and are bound with `UseDefault`. The callable signature
  retains those parameters and their original order.

Public names must match `[A-Za-z_$][A-Za-z0-9_$]*`. Top-level exports share a
namespace, and member names are checked within their owner. Rename Kotlin
overloads individually to export them together. Callable IDs include the
qualified Kotlin name and a digest of the Kotlin signature. Parameter export
names come from their Kotlin names because there is no parameter annotation.

### Registry boundaries

The registry covers the sources visible to a single KSP invocation. It can
include generated declarations added in later rounds. It does not merge KMP
source sets or reconcile separately annotated expect/actual declarations.
Select one export site per expect/actual pair for any invocation that sees both.
When source is unavailable, reference types from dependencies are recorded
without their classpath members or supertypes.

The IR has no visibility or source-location fields on declaration records.
The processor uses KSP locations for diagnostics. The output contains no source
paths. Use-site projections, declaration-site variance, reified type parameters,
platform types, specialized primitive arrays, and inner classes require more
IR detail and produce diagnostics. Type aliases are expanded with their
arguments. KSP does not expose callable context parameters through the public
declaration API. Signatures using them are outside the supported frontend model.

Run the frontend's KSP integration tests with `./gradlew :frontend-ksp:test`.
