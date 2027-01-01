package org.mtr.core.generator.javadsl;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.NoType;
import javax.lang.model.util.Elements;
import javax.tools.*;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/** Reads model declarations without loading business classes or executing initializers. */
public final class SpecGenerator {

	/** Output keys are source paths relative to the generated Java source root. */
	public static Map<String, String> generate(List<Path> sources, List<Path> classpath, String rootPackage) throws IOException {
		return generate(sources, classpath, List.of(rootPackage), null);
	}

	/** A non-null DTO package selects TypeScript instead of Java. */
	public static Map<String, String> generate(List<Path> sources, List<Path> classpath, List<String> rootsByPackage, String dtoPackage) throws IOException {
		return process(sources, classpath, rootsByPackage, dtoPackage, new CodecPlan.Entrances(List.of(), List.of()), false, false);
	}

	/** Emit the exact same model plan as the inventory task. */
	public static Map<String, String> generateJava(List<Path> sources, List<Path> classpath, List<String> roots,
			List<String> c2s, List<String> s2c, boolean relocatedLibraries) throws IOException {
		return process(sources, classpath, roots, null, new CodecPlan.Entrances(c2s, s2c), false, relocatedLibraries);
	}

	/** Analyze without emitting Java or requiring a compiled business module. */
	public static Map<String, String> plan(List<Path> sources, List<Path> classpath, List<String> roots,
			List<String> c2s, List<String> s2c) throws IOException {
		return process(sources, classpath, roots, null, new CodecPlan.Entrances(c2s, s2c), true, false);
	}

	private static Map<String, String> process(List<Path> sources, List<Path> classpath, List<String> rootsByPackage,
			String dtoPackage, CodecPlan.Entrances entrances, boolean planOnly, boolean relocatedLibraries) throws IOException {
		if (sources.isEmpty()) {
			return Map.of();
		}

		final JavaCompiler compiler = Objects.requireNonNull(ToolProvider.getSystemJavaCompiler(), "Model generation requires a JDK");
		final var diagnostics = new DiagnosticCollector<JavaFileObject>();
		try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
			files.setLocationFromPaths(StandardLocation.CLASS_PATH, classpath);
			final var task = (JavacTask) compiler.getTask(null, files, diagnostics, List.of("-proc:none", "--release", "21"), null, files.getJavaFileObjectsFromPaths(sources));
			final var roots = task.analyze();
			final String errors = diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
					.map(Object::toString).collect(Collectors.joining("\n"));
			if (!errors.isEmpty()) {
				throw new IllegalArgumentException(errors);
			}

			final SpecGenerator parser = new SpecGenerator(Trees.instance(task), task.getElements(), rootsByPackage);
			for (final Element root : roots) {
				if (root instanceof TypeElement type && type.getAnnotation(Generate.class) != null) {
					parser.parse(type);
				}
			}
			final var index = new ModelIndex(parser.trees, parser.elements, parser.models.values());
			if (dtoPackage == null) {
				final var plan = new CodecPlan(index, entrances);
				return planOnly ? plan.reports() : JavaModelWriter.render(plan, parser.elements, relocatedLibraries);
			}
			final Map<String, String> outputs = new TreeMap<>();
			for (final Model model : parser.models.values()) {
				if (model.businessPackage.equals(dtoPackage)) {
					outputs.put(TypeScriptWriter.fileName(model.simpleName()) + ".ts", TypeScriptWriter.render(model));
				}
			}
			return outputs;
		}
	}

	private final Trees trees;
	private final Elements elements;
	private final List<String> rootPackages;
	private final Map<TypeElement, Model> models = new LinkedHashMap<>();

	private SpecGenerator(Trees trees, Elements elements, List<String> rootPackages) {
		this.trees = trees;
		this.elements = elements;
		this.rootPackages = rootPackages;
	}

	record Model(TypeElement source, String businessName, String savedTarget, String businessPackage, String packageName, String name, Model parent, String superclass, List<String> interfaces, List<Field> fields, boolean editable) {
		String schemaName() {
			return packageName + "." + name;
		}

		boolean request() {
			return source.getAnnotation(GenerateRequestDto.class) != null;
		}

		boolean manual() {
			return source.getAnnotation(ManualDecodeConstruction.class) != null;
		}

		boolean abstractModel() {
			return source.getModifiers().contains(Modifier.ABSTRACT);
		}

		boolean simulation() {
			return parent != null && (parent.simulation() || businessPackage.equals(parent.businessPackage)
					&& parent.simpleName().equals(simpleName() + "Common"));
		}

		List<Field> data() {
			final List<Field> result = parent == null ? new ArrayList<>() : new ArrayList<>(parent.data());
			fields.stream().filter(f -> !f.context).forEach(result::add);
			return List.copyOf(result);
		}

		String simpleName() {
			return name.substring(0, name.length() - "Schema".length());
		}

		List<Field> parameters(boolean reader) {
			final List<Field> result = new ArrayList<>();
			if (!reader) {
				fields.stream().filter(f -> f.fixed && !f.context && !f.custom() && !f.type.collection() && f.initial == null).forEach(result::add);
			}
			fields.stream().filter(Field::context).forEach(result::add);
			if (parent != null) {
				result.addAll(parent.parameters(reader));
			}
			return result;
		}
	}

	record Field(Element source, String name, String key, ValueType type, boolean fixed, boolean context, String initial, String fallback, boolean useFields) {
		boolean id() {
			return source.getAnnotation(Id.class) != null;
		}

		boolean custom() {
			return source.getAnnotation(CustomEncode.class) != null;
		}

		boolean noC2S() {
			return source.getAnnotation(NoC2S.class) != null;
		}

		SavePolicy policy() {
			if (source.getAnnotation(NoSave.class) != null) return null;
			final var save = source.getAnnotation(Save.class);
			return save == null ? SavePolicy.TRACKED : save.value();
		}

		String capitalized() {
			return Character.toUpperCase(name.charAt(0)) + name.substring(1);
		}
	}

	record ValueType(String javaType, String suffix, String defaultValue, TypeElement enumeration, TypeElement reference, String container) {
		List<String> enumNames() {
			return enumeration.getEnclosedElements().stream().filter(e -> e.getKind() == ElementKind.ENUM_CONSTANT)
					.map(e -> e.getSimpleName().toString()).toList();
		}

		boolean collection() {
			return container != null;
		}

		boolean map() {
			return "StringMap".equals(suffix);
		}

		boolean list() {
			return collection() && !map();
		}
	}

	private String typeName(TypeElement type, Class<? extends Annotation> annotation, String fallback) {
		final List<String> names = typeNames(type, annotation);
		return names.isEmpty() ? fallback : names.getFirst();
	}

	// Mirrors expose only explicitly supplied arguments, including class literals from source stubs.
	private List<String> typeNames(TypeElement type, Class<? extends Annotation> annotation) {
		for (final AnnotationMirror mirror : type.getAnnotationMirrors()) {
			if (!mirror.getAnnotationType().toString().equals(annotation.getName())) continue;
			final var arguments = mirror.getElementValues().values();
			if (annotation == SavedEntity.class && arguments.isEmpty()) return List.of();
			final String label = "@" + annotation.getSimpleName();
			if (arguments.size() != 1) {
				throw error(trees, type, label + " requires either value or " + (annotation == JavaImplements.class ? "names" : "name"));
			}
			final AnnotationValue argument = arguments.iterator().next();
			if (argument.getValue() instanceof List<?> items) {
				if (items.isEmpty()) throw error(trees, type, label + " requires at least one interface");
				return items.stream().map(item -> typeArgument(type, annotation, (AnnotationValue) item)).toList();
			}
			if (annotation == SavedEntity.class && argument.getValue() instanceof NoType) return List.of();
			return List.of(typeArgument(type, annotation, argument));
		}
		return List.of();
	}

	private String typeArgument(TypeElement type, Class<? extends Annotation> annotation, AnnotationValue argument) {
		final Object value = argument.getValue();
		if (value instanceof String name) {
			final boolean generic = annotation == JavaExtends.class || annotation == JavaImplements.class;
			if (generic ? validTypeName(name) : qualifiedName(name)) return name;
			throw error(trees, type, "Expected a fully qualified type name for @" + annotation.getSimpleName());
		}
		if (value instanceof DeclaredType declared && declared.asElement() instanceof TypeElement target) {
			final ElementKind kind = target.getKind();
			final boolean valid = annotation == JavaImplements.class
					? kind == ElementKind.INTERFACE
					: kind == ElementKind.CLASS || kind == ElementKind.RECORD && annotation != JavaExtends.class;
			if (valid) return target.getQualifiedName().toString();
		}
		throw error(trees, type, "Invalid type literal for @" + annotation.getSimpleName() + ": " + argument);
	}

	private Model parse(TypeElement type) {
		if (models.containsKey(type)) {
			return models.get(type);
		}
		final String specName = type.getSimpleName().toString();
		if (!(type.getEnclosingElement() instanceof PackageElement pkg)) throw error(trees, type, "Expected a top-level model");
		final String packageName = pkg.getQualifiedName().toString();
		final String outputPackage = ModelSymbols.generatedPackage(packageName, rootPackages);
		if (type.getKind() != ElementKind.CLASS || !specName.endsWith("Spec") || specName.equals("Spec") || packageName.isEmpty()) {
			throw error(trees, type, "Expected a top-level XxxSpec class in a named package");
		}
		if (!type.getInterfaces().isEmpty() || !type.getTypeParameters().isEmpty()) {
			throw error(trees, type, "Use @JavaImplements for interfaces. Generic models are not supported yet");
		}
		final TypeElement base = (TypeElement) ((DeclaredType) type.getSuperclass()).asElement();
		Model parent = null;
		if (!base.getQualifiedName().contentEquals("java.lang.Object")) {
			if (base.getAnnotation(Generate.class) == null) {
				throw error(trees, type, "Data parent must have @Generate");
			}
			parent = parse(base);
		}
		final String superclass = typeName(type, JavaExtends.class, parent == null ? null : parent.schemaName());
		final List<String> interfaces = typeNames(type, JavaImplements.class);

		final List<Field> fields = new ArrayList<>();
		final Set<String> keys = new HashSet<>();
		final Set<String> names = new HashSet<>();
		for (Model ancestor = parent; ancestor != null; ancestor = ancestor.parent) {
			for (final Field field : ancestor.fields) {
				names.add(field.capitalized());
				if (!field.context) {
					keys.add(field.key);
				}
			}
		}
		for (final Element member : type.getEnclosedElements()) {
			if (member.getAnnotation(Generate.class) != null) {
				throw error(trees, member, "Nested models are not supported");
			}
			if (member.getKind() != ElementKind.FIELD || member.getModifiers().contains(Modifier.STATIC)) {
				continue;
			}

			final Field field = parseField(member);
			if (!names.add(field.capitalized()) || field.name.equals("$fields")) {
				throw error(trees, member, "Reserved or shadowed field name");
			}
			if (!field.context && (field.key.isEmpty() || !keys.add(field.key))) {
				throw error(trees, member, "Empty or duplicate serialized key '" + field.key + "'");
			}
			fields.add(field);
		}
		// Empty requests have a real wire layout: a zero-length MessagePack array.
		final String target = typeName(type, JavaClass.class, packageName + "." + specName.substring(0, specName.length() - 4));
		final String savedTarget = type.getAnnotation(SavedEntity.class) == null ? null : typeName(type, SavedEntity.class, target);
		final Model model = new Model(type, target, savedTarget, packageName, outputPackage, specName.substring(0, specName.length() - 4) + "Schema", parent, superclass, interfaces, List.copyOf(fields), type.getAnnotation(TsEditable.class) != null);
		models.put(type, model);
		return model;
	}

	static boolean qualifiedName(String name) {
		return name.contains(".") && javax.lang.model.SourceVersion.isName(name);
	}

	private static boolean validTypeName(String name) {
		final int start = name.indexOf('<');
		if (start < 0) {
			return qualifiedName(name);
		}
		return name.endsWith(">") && qualifiedName(name.substring(0, start))
				&& Arrays.stream(name.substring(start + 1, name.length() - 1).split(",", -1))
				.allMatch(argument -> qualifiedName(argument.trim()));
	}

	// javac may keep a leading TYPE_USE in the variable modifiers rather than on
	// the attributed mirror. Resolve annotation symbols at both syntactic sites.
	private boolean useFields(Element member, List<? extends AnnotationTree> annotations) {
		for (final AnnotationTree annotation : annotations) {
			final TreePath path = TreePath.getPath(trees.getPath(member), annotation.getAnnotationType());
			if (path != null && trees.getElement(path) instanceof TypeElement type && type.getQualifiedName().contentEquals(UseFields.class.getName())) {
				return true;
			}
		}
		return false;
	}

	private boolean useFields(Element member, Tree tree) {
		if (tree instanceof AnnotatedTypeTree annotated) return useFields(member, annotated.getAnnotations());
		if (tree instanceof ParameterizedTypeTree parameterized) return useFields(member, parameterized.getType());
		return false;
	}

	private Field parseField(Element member) {
		final String name = member.getSimpleName().toString();
		final SerializedName alias = member.getAnnotation(SerializedName.class);
		final LoadDefault loadDefault = member.getAnnotation(LoadDefault.class);
		final Range range = member.getAnnotation(Range.class);
		final Size size = member.getAnnotation(Size.class);
		final TsEnum options = member.getAnnotation(TsEnum.class);
		final VariableTree variable = (VariableTree) trees.getTree(member);
		final ExpressionTree initializer = variable.getInitializer();
		final boolean direct = useFields(member, variable.getModifiers().getAnnotations()) || useFields(member, variable.getType());
		final boolean item = variable.getType() instanceof ParameterizedTypeTree generic
				&& generic.getTypeArguments().stream().anyMatch(t -> useFields(member, t));
		if (member.getAnnotation(ConstructorContext.class) != null) {
			if (member.getAnnotationMirrors().stream().anyMatch(a -> a.getAnnotationType().toString().startsWith(Generate.class.getPackageName() + ".")
					&& !a.getAnnotationType().toString().equals(ConstructorContext.class.getName())) || direct || item || initializer != null) {
				throw error(trees, member, "Constructor context cannot have data annotations or an initializer");
			}
			return new Field(member, name, null, new ValueType(member.asType().toString(), null, null, null, null, null), true, true, null, null, false);
		}
		final ValueType type = ModelTypes.resolve(member, trees);
		if (direct && type.list()) throw error(trees, member, "Place @UseFields on the list element");
		if (range != null && (!Set.of("Int", "Long", "Double").contains(type.suffix) || !(range.min() <= range.max()))) {
			throw error(trees, member, "Invalid numeric @Range");
		}
		if (size != null && (!type.collection() || size.min() < 0 || size.min() > size.max())) {
			throw error(trees, member, "Invalid collection @Size");
		}
		if (options != null && (type.enumeration == null || options.value().length == 0
				|| new HashSet<>(List.of(options.value())).size() != options.value().length
				|| (!List.of(options.value()).equals(List.of("")) && !type.enumNames().containsAll(List.of(options.value()))))) {
			throw error(trees, member, "Expected distinct @TsEnum names declared by the field's enum");
		}
		final boolean fixed = type.collection() || member.getAnnotation(Final.class) != null;
		String initial = null;
		String fallback = type.defaultValue;
		if (type.collection() || type.reference != null) {
			if (loadDefault != null || initializer != null && !emptyCollection(member, initializer, type)) {
				throw error(trees, member, "Only empty collection construction is supported for collection and model fields");
			}
		} else {
			if (initializer != null) {
				initial = ModelTypes.initializer(member, initializer, type, trees, elements);
				if (options != null && !List.of(options.value()).contains(initial.substring(initial.lastIndexOf('.') + 1))) {
					throw error(trees, member, "@TsEnum excludes the initializer");
				}
			}
			if (loadDefault != null) {
				fallback = ModelTypes.readDefault(member, loadDefault.value(), type, trees, elements);
			} else if (!fixed && initial != null) {
				fallback = initial;
			}
		}
		return new Field(member, name, alias == null ? name : alias.value(), type, fixed, false, initial, fallback, direct || item);
	}

	private boolean emptyCollection(Element member, ExpressionTree initializer, ValueType type) {
		if (!type.collection() || !(initializer instanceof NewClassTree creation)
				|| !creation.getArguments().isEmpty() || creation.getClassBody() != null) return false;
		final var created = trees.getTypeMirror(new TreePath(trees.getPath(member), initializer));
		// A Map declaration may explicitly initialize the LinkedHashMap the generator would use.
		if (type.map()) return created instanceof DeclaredType actual && type.container().equals(actual.asElement() + "<>");
		return created.toString().equals(member.asType().toString());
	}

	static IllegalArgumentException error(Trees trees, Element element, String message) {
		final var path = trees.getPath(element);
		final var unit = path.getCompilationUnit();
		final long offset = trees.getSourcePositions().getStartPosition(unit, path.getLeaf());
		return new IllegalArgumentException("%s:%d:%d: %s: %s".formatted(unit.getSourceFile().getName(),
				unit.getLineMap().getLineNumber(offset), unit.getLineMap().getColumnNumber(offset), element.getSimpleName(), message));
	}
}
