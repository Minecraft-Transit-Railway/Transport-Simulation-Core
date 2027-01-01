# Schemas and Code Generation

## Java data models

Edit the model in [src/dataModel/java](../src/dataModel/java), for example
[PositionSpec.java](../src/dataModel/java/org/mtr/core/data/PositionSpec.java)
or [StationExitSpec.java](../src/dataModel/java/org/mtr/core/data/StationExitSpec.java).
Run `./gradlew generateModels` for Java or `./gradlew generateSchemaClasses` for
Java and website DTOs. The main source set consumes the Java output under
`build/generated/sources/dataModel/main/java`. Classes in different packages,
such as data.Position and oba.Position, have independent declarations.

Reload the Gradle project in IntelliJ IDEA to import the `dataModel` source set.
Its compile classpath supplies the `org.mtr.core.generator.javadsl` annotations
and FastUtil to both the IDE and the generator. Gradle disables
`compileDataModelJava`. The generator analyzes the declarations without emitting
class files or depending on compiled main classes.

The generator reads explicitly annotated `@Generate` top-level classes
ending in `Spec`. It inserts `generated` after the configured root package
(`org.mtr.core` here) and emits an abstract `XxxSchema` class using
the existing reader and writer APIs. Use `@Final` for constructor fields and
`@SerializedName` for a different JSON or MessagePack key. Mutable fields
keep their values when a key is absent during updates. Model declarations and
annotations stay off the runtime classpath.

* Scalars support boolean, int, long, double, String and visible enums. Use a
  literal or enum constant as an initializer. A fixed field with an initializer
  drops out of the ordinary constructor and uses the legacy type fallback on
  read. Mutable fields keep their initializer by default. Override missing-key
  behavior on construction with `@ReadDefault("-1")` or an enum constant name.
* Use FastUtil BooleanArrayList, IntArrayList, LongArrayList, DoubleArrayList
  or ObjectArrayList of String or another generated model. Lists have a final
  reference. A present array replaces contents in place.
* For String keys and String values, use `Map<String, String>` (defaults to
  `LinkedHashMap`), `LinkedHashMap`, or FastUtil `Object2ObjectArrayMap`,
  `Object2ObjectLinkedOpenHashMap` or `Object2ObjectOpenHashMap`. Map fields
  start empty and retain their identity when a request replaces the entries.
  Choose an insertion-ordered implementation when order matters. OpenHashMap
  does not promise order. Array maps are limited to 1024 entries per field
  because building one takes quadratic time. MessagePack preserves iteration
  order and rejects duplicate keys. JSON uses objects, which external tools
  may reorder. The TypeScript type is `Record<string, string>`.
* For object properties, refer to the **business class** (e.g. Position).
  `generateModelSymbols` parses the public ReaderBase constructors and enums
  from main into a separate, uncompiled dataModel source directory. It never
  compiles main to get its types. Reader-only constructors take priority.
  A second Data or ResourceProvider parameter generates the legacy abstract
  `<field>DataParameter()` or `<field>ResourceProviderParameter()` hook.
  A mutable object still requires the nullable getDefaultX() hook.
  Referencing a Spec directly is also supported for models with no business
  symbols yet. That path binds contexts by unique type, without legacy hooks.
* Extend a model to inherit its fields. Local fixed inputs precede local
  contexts and inherited arguments. @JavaExtends and @JavaImplements take
  qualified names, including a single level of concrete type arguments.
  A business bridge must forward the inherited constructors and serialization
  calls. Spec type parameters and records are outside the compatibility phase.
* The random ID initializer is supported as `@Final long id = new java.util.Random().nextLong();`.
  It runs only when creating a new object. @Range applies to scalar values or
  numeric list elements and @Size to collection size. Neither changes runtime checks.
* Legacy models use the org.mtr.legacy root. Other Core modules use org.mtr.core.
* `generateMapDtos` produces map DTOs. `generateSchemaClasses` publishes them to
  `website/src/app/entity/generated`. Use @TsEditable for editable models,
  @TsEnum({"A", "B"}) for explicit enum choices. MTR uses the same task types
  with the shaded Core artifact, the org.mtr and org.mtr.legacy roots and the
  resource DTO package. Publish Core and Build Tools together before MTR sync.
