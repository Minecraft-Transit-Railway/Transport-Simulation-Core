package org.mtr.core.generator.javadsl;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.Elements;
import javax.tools.*;
import java.io.IOException;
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
			final Map<String, String> outputs = new TreeMap<>();
			final Set<Model> checked = Collections.newSetFromMap(new IdentityHashMap<>());
			for (final Model model : parser.models.values()) {
				parser.validateConstruction(model, Collections.newSetFromMap(new IdentityHashMap<>()), checked);
				if (dtoPackage == null) {
					final String path = model.packageName.replace('.', '/') + "/" + model.name + ".java";
					outputs.put(path, LegacyJavaWriter.render(model, parser.elements, parser.models));
				} else if (model.businessPackage.equals(dtoPackage)) {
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

	record Model(String businessPackage, String packageName, String name, Model parent, String superclass, List<String> interfaces, List<Field> fields, boolean editable) {
		String simpleName() {
			return name.substring(0, name.length() - "Schema".length());
		}

		List<Field> parameters(boolean reader) {
			final List<Field> result = new ArrayList<>();
			if (!reader) {
				fields.stream().filter(f -> f.fixed && !f.context && !f.type.list() && f.initial == null).forEach(result::add);
			}
			fields.stream().filter(Field::context).forEach(result::add);
			if (parent != null) {
				result.addAll(parent.parameters(reader));
			}
			return result;
		}

		List<Field> matchingContexts(Field required) {
			return parameters(true).stream().filter(f -> f.type.javaType.equals(required.type.javaType)).toList();
		}
	}

	record Field(Element source, String name, String key, ValueType type, boolean fixed, boolean context, String initial, String fallback) {
		String capitalized() {
			return Character.toUpperCase(name.charAt(0)) + name.substring(1);
		}
	}

	record ValueType(String javaType, String suffix, String defaultValue, TypeElement enumeration, TypeElement reference, String container) {
		List<String> enumNames() {
			return enumeration.getEnclosedElements().stream().filter(e -> e.getKind() == ElementKind.ENUM_CONSTANT)
					.map(e -> e.getSimpleName().toString()).toList();
		}

		boolean list() {
			return container != null;
		}
	}

	// getChild returns an empty reader for absent keys. Only unconditional constructor
	// calls form dangerous cycles. Lists and unpackChild stop at missing input.
	private void validateConstruction(Model model, Set<Model> active, Set<Model> checked) {
		if (checked.contains(model)) {
			return;
		}
		active.add(model);
		if (model.parent != null) {
			validateConstruction(model.parent, active, checked);
		}
		for (final Field field : model.fields) {
			if (field.type.reference == null) {
				continue;
			}
			Model child = models.get(field.type.reference);
			if (child != null) {
				validateContexts(model, field);
			} else {
				if (ModelTypes.readerConstructor(field.type.reference) == null) {
					throw error(trees, field.source, "Referenced model is missing from generation inputs");
				}
				final String targetName = field.type.reference.getQualifiedName().toString();
				child = models.values().stream().filter(m -> (m.businessPackage + "." + m.simpleName()).equals(targetName)).findFirst().orElse(null);
			}
			if (child != null && field.fixed && !field.type.list()) {
				for (Model target = child; target != null; target = target.parent) {
					if (active.contains(target)) {
						throw error(trees, field.source, "Recursive fixed child construction");
					}
				}
				validateConstruction(child, active, checked);
			}
		}
		active.remove(model);
		checked.add(model);
	}

	private void validateContexts(Model owner, Field field) {
		final Model child = models.get(field.type.reference);
		if (child == null) {
			throw error(trees, field.source, "Referenced model is missing from generation inputs");
		}
		for (final Field required : child.parameters(true)) {
			if (owner.matchingContexts(required).size() != 1) {
				throw error(trees, field.source, "Missing or ambiguous constructor context " + required.type.javaType);
			}
		}
	}

	private Model parse(TypeElement type) {
		if (models.containsKey(type)) {
			return models.get(type);
		}
		final String specName = type.getSimpleName().toString();
		final String packageName = ((PackageElement) type.getEnclosingElement()).getQualifiedName().toString();
		final String rootPackage = rootPackages.stream().filter(root -> packageName.equals(root) || packageName.startsWith(root + "."))
				.max(Comparator.comparingInt(String::length)).orElseThrow(() -> error(trees, type, "Model package must be within " + rootPackages));
		final String outputPackage = rootPackage + ".generated" + packageName.substring(rootPackage.length());
		if (type.getKind() != ElementKind.CLASS || !specName.endsWith("Spec") || specName.equals("Spec") || packageName.isEmpty()) {
			throw error(trees, type, "Expected a top-level XxxSpec class in a named package; record generation is not implemented yet");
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
		final JavaExtends bridge = type.getAnnotation(JavaExtends.class);
		final String superclass = bridge != null ? bridge.value() : parent == null ? null : parent.packageName + "." + parent.name;
		final JavaImplements extra = type.getAnnotation(JavaImplements.class);
		final List<String> interfaces = extra == null ? List.of() : List.of(extra.value());
		if ((superclass != null && !validTypeName(superclass)) || interfaces.stream().anyMatch(s -> !validTypeName(s))) {
			throw error(trees, type, "Expected a qualified Java type name");
		}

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
			if (!names.add(field.capitalized()) || field.name.equals("readerBase")) {
				throw error(trees, member, "Reserved or shadowed field name");
			}
			if (!field.context && (field.key.isEmpty() || !keys.add(field.key))) {
				throw error(trees, member, "Empty or duplicate serialized key '" + field.key + "'");
			}
			fields.add(field);
		}
		if (fields.isEmpty() && parent == null) {
			throw error(trees, type, "No instance fields");
		}
		final Model model = new Model(packageName, outputPackage, specName.substring(0, specName.length() - 4) + "Schema", parent, superclass, interfaces, List.copyOf(fields), type.getAnnotation(TsEditable.class) != null);
		models.put(type, model);
		return model;
	}

	private static boolean validTypeName(String name) {
		final int start = name.indexOf('<');
		if (start < 0) {
			return javax.lang.model.SourceVersion.isName(name);
		}
		return name.endsWith(">") && javax.lang.model.SourceVersion.isName(name.substring(0, start))
				&& Arrays.stream(name.substring(start + 1, name.length() - 1).split(",", -1))
				.allMatch(argument -> javax.lang.model.SourceVersion.isName(argument.trim()));
	}

	private Field parseField(Element member) {
		final String name = member.getSimpleName().toString();
		final SerializedName alias = member.getAnnotation(SerializedName.class);
		final ReadDefault readDefault = member.getAnnotation(ReadDefault.class);
		final Range range = member.getAnnotation(Range.class);
		final Size size = member.getAnnotation(Size.class);
		final TsEnum options = member.getAnnotation(TsEnum.class);
		final ExpressionTree initializer = ((VariableTree) trees.getTree(member)).getInitializer();
		if (member.getAnnotation(ConstructorContext.class) != null) {
			if (alias != null || readDefault != null || initializer != null || range != null || size != null || options != null) {
				throw error(trees, member, "Constructor context cannot have a key or default");
			}
			return new Field(member, name, null, new ValueType(member.asType().toString(), null, null, null, null, null), true, true, null, null);
		}
		final ValueType type = ModelTypes.resolve(member, trees);
		if (range != null && (!Set.of("Int", "Long", "Double").contains(type.suffix) || !(range.min() <= range.max()))) {
			throw error(trees, member, "Invalid numeric @Range");
		}
		if (size != null && (!type.list() || size.min() < 0 || size.min() > size.max())) {
			throw error(trees, member, "Invalid collection @Size");
		}
		if (options != null && (type.enumeration == null || options.value().length == 0
				|| new HashSet<>(List.of(options.value())).size() != options.value().length
				|| (!List.of(options.value()).equals(List.of("")) && !type.enumNames().containsAll(List.of(options.value()))))) {
			throw error(trees, member, "Expected distinct @TsEnum names declared by the field's enum");
		}
		final boolean fixed = type.list() || member.getAnnotation(Final.class) != null;
		String initial = null;
		String fallback = type.defaultValue;
		if (type.list() || type.reference != null) {
			if (readDefault != null || initializer != null && !(type.list() && initializer instanceof NewClassTree creation
					&& creation.getArguments().isEmpty() && creation.getClassBody() == null
					&& trees.getTypeMirror(new TreePath(trees.getPath(member), initializer)).toString().equals(member.asType().toString()))) {
				throw error(trees, member, "Only empty list construction is supported for collection and model fields");
			}
		} else {
			if (initializer != null) {
				initial = ModelTypes.initializer(member, initializer, type, trees, elements);
				if (options != null && !List.of(options.value()).contains(initial.substring(initial.lastIndexOf('.') + 1))) {
					throw error(trees, member, "@TsEnum excludes the initializer");
				}
			}
			if (readDefault != null) {
				fallback = ModelTypes.readDefault(member, readDefault.value(), type, trees, elements);
			} else if (!fixed && initial != null) {
				fallback = initial;
			}
		}
		return new Field(member, name, alias == null ? name : alias.value(), type, fixed, false, initial, fallback);
	}

	static IllegalArgumentException error(Trees trees, Element element, String message) {
		final var path = trees.getPath(element);
		final var unit = path.getCompilationUnit();
		final long offset = trees.getSourcePositions().getStartPosition(unit, path.getLeaf());
		return new IllegalArgumentException("%s:%d:%d: %s: %s".formatted(unit.getSourceFile().getName(),
				unit.getLineMap().getLineNumber(offset), unit.getLineMap().getColumnNumber(offset), element.getSimpleName(), message));
	}
}
