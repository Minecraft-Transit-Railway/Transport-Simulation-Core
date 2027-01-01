# Spec 与 Schema

本仓库用 Spec/Schema 机制为需要存盘、读写 JSON 或网络传输的字段生成编解码器。这些字段写进 `src/dataModel/java` 下的 `*Spec` 类。按照其内部定义，将自动生成 `*Schema` 类，而实际的业务类就通过继承它来得到编解码函数。其它的不需要存盘/网络传输的字段则可以放在实际业务类型里面，而不需要走这一套系统。

> 本文中，TSC（Transport Simulation Core）指模拟端，Common 指 MTR 与模拟端共用的部分，MTR 指 MTR 服务器侧或客户端侧。

## 给现有模型加字段

Spec 和业务类使用相同包名，分别放在 `src/dataModel/java` 和 `src/main/java`。以车站出口的 [StationExitSpec](../src/dataModel/java/org/mtr/core/data/StationExitSpec.java) 和 [StationExit](../src/main/java/org/mtr/core/data/StationExit.java) 为例。

```java
@Generate
public class StationExitSpec {
    String name;
    ObjectArrayList<String> destinations;
}
```

`StationExit extends StationExitSchema`，可直接访问生成的 `protected` 字段。在实际业务中，它作为一个字段随车站一起存盘和传输，这不需要额外配置就可以直接支持。

**修饰符与可见性** Spec 字段不论写成什么可见性，生成后都是 `protected`。`static` 字段被忽略。注：不可变字段用 `@Final` 声明，而不用 Java 的 `final`。

**支持的类型** 基本类型支持 `boolean`、`int`、`long`、`double`，标量支持 `String` 和枚举，模型支持已登记的其他模型。列表支持 FastUtil 的 `BooleanArrayList`、`IntArrayList`、`LongArrayList`、`DoubleArrayList` 和 `ObjectArrayList<T>`。目前不支持 `byte`、`short`、`float`、装箱数值、数组、`Map`、`Set` 和 `ObjectArrayList<Enum>`，如有需要，可以改生成器加上。

**默认值**

| Spec 声明            | 新建                                             | 缺 key 读取                                                |
| -------------------- | ------------------------------------------------ | ---------------------------------------------------------- |
| 可变标量             | 初值（无初值取 `0` / `false` / `""` / 首个枚举） | 同新建                                                     |
| `@Final` 标量        | 无初值为构造参数，有初值取初值                   | 类型默认值（如随机 ID 读作 `0`），可用 `@LoadDefault` 覆盖 |
| 非 `@Final` 普通模型 | `null`                                           | `null`                                                     |
| `@Final` 普通模型    | 构造参数                                         | 按空对象解码                                               |
| `record` 值类型      | `DEFAULT` 常量                                   | `DEFAULT` 常量                                             |
| 列表                 | 空列表                                           | 空列表                                                     |

## 继承分层

| 场景                                      | Spec 声明                                                 | 继承链                                                       |
| ----------------------------------------- | --------------------------------------------------------- | ------------------------------------------------------------ |
| 两端代码相同                              | `StationSpec`                                             | `StationSchema → Station`                                    |
| 模拟端有额外逻辑/字段，但额外字段不用存盘 | `LandmarkCommonSpec`（标 `@SavedEntity(Landmark.class)`） | `LandmarkCommonSchema → LandmarkCommon → Landmark`           |
| 模拟端有额外字段需要存盘                  | `DepotCommonSpec`、`DepotSpec`                            | `DepotCommonSchema → DepotCommon → DepotSchema → Depot`      |
| 客户端需要专用逻辑                        | `VehicleCommonSpec`、`VehicleSpec`                        | `VehicleCommonSchema → VehicleCommon` ； `VehicleCommon → VehicleSchema → Vehicle` ； `VehicleCommon → VehicleExtension` |

> X → Y 代表 Y 是 X 的子类。

模拟端有额外存档字段时，Spec 用 `extends` 表达数据继承，同时用 `@JavaExtends` 指向手写的公共类。

```java
@Generate
@JavaExtends(DepotCommon.class)
public class DepotSpec extends DepotCommonSpec {
    // 仅模拟端保存的字段
}
```

**`*CommonSpec`** 两端共享的字段写在这里。需要上网络或生成编辑请求（`@GenerateRequestDto`）的字段，都放在这一层。

**`*Spec`** 继承同包的 `*CommonSpec` 时，表示这个类是 TSC 端专用的。生成器识别该配对后，会禁止它及其子类在网络上传输。

**`*Common`** 放置两端共享的访问器和业务逻辑。

**业务终端类** 模拟端的 `Xxx` 放置模拟端逻辑和缓存。客户端的 `XxxExtension` 放置客户端逻辑。

**`record` 值类型** 对于例如 [Position](../src/main/java/org/mtr/core/data/Position.java) 的 record，将 `record` 写在 `main`。同包的 [PositionSpec](../src/dataModel/java/org/mtr/core/data/PositionSpec.java) 标 `@Generate`，按相同名称、类型和顺序声明各分量。生成的 Schema 只提供静态编解码方法，业务类无需继承它。若它作为单个嵌套字段参与磁盘或 JSON 解码，需提供 `public static final T DEFAULT`。

## 注解

### 基础声明

| 注解                        | 作用                                                         |
| --------------------------- | ------------------------------------------------------------ |
| `@Generate`                 | 标记参与生成的 `*Spec`。只作基类的 Spec 可声明为 `abstract`。 |
| `@Final`                    | 只赋一次值的字段（如创建后不再变的 ID 或配置）。没写初值的非列表 `@Final` 字段会成为新建构造参数。<br />注：一个 final 的列表，它的内容是可修改的。 |
| `@SerializedName("oldKey")` | 需要用和 Java 字段名不同的名称在磁盘和 JSON 中读写时使用。   |
| `@LoadDefault("...")`       | 指定读取缺 key 时的默认值。填入按类型解析的文本，如 `"100"`、`"true"`、`"abc"`、`"TRAIN"`。<br />注：直接 `foo = 100` 的默认值，是新建时的默认值；通过此途径可以给读取缺 key 时设定不同的默认值。 |
| `@ConstructorContext`       | 构造时需要外部传入的依赖项目（如 `Data`）。生成器会把它作为构造参数传入，并顺带转发给需要它的嵌套模型。 |

### 读写入口

| 注解                  | 作用                                                         |
| --------------------- | ------------------------------------------------------------ |
| `@SavedEntity`        | 需要作为存档顶层实体单独读写时使用。如果读盘后要构造子类，把目标类传进去（如 `@SavedEntity(Landmark.class)`）；省略时加载当前业务类。 |
| `@Id`                 | 标记用来唯一标识这行数据的 ID 字段。像 Rail 这种 ID 由端点算出来的实体不用标。 |
| `@NoSave`             | 这个字段需要在网络上传输，但是不要存盘。                     |
| `@GenerateJsonCodec`  | 需要用 Gson 读写 JSON 时使用，生成 `encodeJson` 和 `decodeJson`。默认读写都有，单向时传 `Direction.LOAD` 或 `Direction.DUMP`。 |
| `@GenerateRequestDto` | 客户端需要编辑这个模型并提交修改时使用。会生成嵌套的 `Request` record 和 `applyRequestFields` 方法，上行消息可直接引用 `Station.Request` 这类类型。 |
| `@NoC2S`              | 这个字段只由服务端控制，不应出现在客户端的编辑请求里。意思就是要从 Request DTO 中排除。<br />注：仅配合 `@GenerateRequestDto` 生效。当这个类被作为另一个 `Request` 的项目发送时则会全部发送。 |

普通网络消息把业务类全限定名加到 [build.gradle.kts](../build.gradle.kts) 的 `c2sEntries`（发给服务端）或 `s2cEntries`（发给客户端），用到的嵌套类型生成器会自动补齐。`Request` 不用手动登记。

### 构造与存储

| 注解                                            | 作用                                                         |
| ----------------------------------------------- | ------------------------------------------------------------ |
| `@JavaExtends`、`@JavaImplements`、`@JavaClass` | 需要手写指定生成类的父类、额外接口，或者业务类不是默认名称时使用。推荐传 `.class`（如 `@JavaExtends(DepotCommon.class)`、`@JavaImplements({A.class, B.class})`），也支持 `name = "..."` 或 `names = {...}`。 |
| `@Save(SavePolicy.…)`                           | 决定字段的保存时机。40002 将根实体按策略分组。自动保存和停服时检查 `TRACKED` 配置，按行保存变化。仅在停服时检查 `TRACKED_DEFERRED`，按行保存到 `tracked_deferred/`。停服时将 `ALWAYS_DEFERRED` 按命名空间整份写到 `simulation_state/<namespace>`，包括空状态。`ALWAYS` 预留。 |
| `@CustomEncode`                                 | 业务类里不想直接保存这个字段，而是自己维护另一套结构时使用（比如 [SidingSpec](../src/dataModel/java/org/mtr/core/data/SidingSpec.java) 运行时维护车辆 Map，但是要保存成一个列表）。Schema 不生成该字段，改为要求业务类实现 `encode<FieldName>(MessagePacker)`。<br />注：模型同时启用 `@GenerateRequestDto` 时，这种字段必须再加 `@NoC2S`，因为无法自动给它生成相应 encoder。 |
| `@UseFields`                                    | 读取时不想马上把嵌套对象构造成业务类，只想先拿着它的 `Fields` 数据对象时使用，例如 `ObjectArrayList<@UseFields Vehicle>`。 |
| `@ManualDecodeConstruction`                     | 对象构造还依赖业务条件、没法在解码时直接 `new` 出来时使用。生成器只提供 `XxxSchema.Fields` 解码入口，何时构造由业务代码决定。 |

### 其他

| 注解                     | 作用                                                         |
| ------------------------ | ------------------------------------------------------------ |
| `@TsEditable`、`@TsEnum` | 调整导出的 TypeScript DTO，仅作用于 `org.mtr.core.map` 和 `org.mtr.resource`。 |
| `@Range`、`@Size`        | 标注数值范围或列表长度约定。生成器会检查注解参数写法，但目前不会做运行时校验，也不会导出到 TS。 |

## 生成之后

**运行生成** 改完 Spec 后运行 `./gradlew generateModels`，生成结果位于 `build/generated/sources/dataModel/main/java` 的 `.generated.` 子包下，只提交 Spec 和手写代码即可。如果 Spec 找不到 `main` 里新加的类型，把对应源码加到 Gradle `generateModelSymbols` 任务的 `businessSources` 里再重新生成。

**补构造器** 要支持磁盘或 JSON 自动解码时，业务类需提供 `public Xxx(Fields fields, …)`；要支持网络自动解码时，需提供 `public Xxx(MessageUnpacker in, …) throws IOException`。两者直接转发给 `super` 就行。

**构造参数顺序** 如果同时有 `@Final` 字段和 `@ConstructorContext`，三处顺序不同。新建构造器是 `本层无初值的 @Final 非列表字段 → 本层上下文 → 父层参数`；`Fields` 构造器是 `Fields → 本层上下文 → 父层上下文`；静态 `decode*` 入口会把所需上下文去重并按全限定名排序。

**实现原地编辑** 用了 `@GenerateRequestDto` 时，可以把 `applyRequestFields(Request)` 重写为 `public`。返回 `true` 表示接受修改，`false` 表示拒绝。注意这里没有回滚，校验要写在调用 `super` 之前；默认的 `super` 只更新可变字段和列表内容，会忽略 `@Id` 和 `@Final` 字段的差异。另外，从现有对象构建的 `Request` 和 `Fields` 都是浅复制，跨线程或延迟发送前记得处理好引用所有权。
