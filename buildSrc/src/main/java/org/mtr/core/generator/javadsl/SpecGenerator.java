package org.mtr.core.generator.javadsl;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.Trees;

import javax.lang.model.element.*;
import javax.tools.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

/** Reads scalar model declarations without loading business classes or executing initializers. */
public final class SpecGenerator {

	private SpecGenerator() {
	}

	/** Output keys are source paths relative to the generated Java source root. */
	public static Map<String, String> generate(List<Path> sources, List<Path> classpath, String rootPackage) throws IOException {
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

			final Trees trees = Trees.instance(task);
			final Map<String, String> outputs = new TreeMap<>();
			for (final Element root : roots) {
				if (root instanceof TypeElement type && type.getAnnotation(Generate.class) != null) {
					final Model model = parse(trees, type, rootPackage);
					final String path = model.packageName.replace('.', '/') + "/" + model.name + ".java";
					if (outputs.putIfAbsent(path, LegacyJavaWriter.render(model, task.getElements())) != null) {
						throw error(trees, type, "Duplicate generated class " + path);
					}
				}
			}
			return outputs;
		}
	}

	record Model(String packageName, String name, List<Field> fields) {
	}

	record Field(String name, String key, Scalar type, boolean fixed) {
	}

	enum Scalar {
		BOOLEAN("boolean", "Boolean", "false"),
		INT("int", "Int", "0"),
		LONG("long", "Long", "0"),
		DOUBLE("double", "Double", "0"),
		STRING("java.lang.String", "String", "\"\"");

		final String javaType;
		final String methodSuffix;
		final String fallback;

		Scalar(String javaType, String methodSuffix, String fallback) {
			this.javaType = javaType;
			this.methodSuffix = methodSuffix;
			this.fallback = fallback;
		}
	}

	private static Model parse(Trees trees, TypeElement type, String rootPackage) {
		final String specName = type.getSimpleName().toString();
		final String packageName = ((PackageElement) type.getEnclosingElement()).getQualifiedName().toString();
		if (!packageName.equals(rootPackage) && !packageName.startsWith(rootPackage + ".")) {
			throw error(trees, type, "Model package must be within " + rootPackage);
		}
		final String outputPackage = rootPackage + ".generated" + packageName.substring(rootPackage.length());
		if (type.getKind() != ElementKind.CLASS || !specName.endsWith("Spec") || specName.equals("Spec") || packageName.isEmpty()) {
			throw error(trees, type, "Expected a top-level XxxSpec class in a named package; record generation is not implemented yet");
		}
		final ClassTree declaration = trees.getTree(type);
		if (declaration.getExtendsClause() != null || !type.getInterfaces().isEmpty() || !type.getTypeParameters().isEmpty()) {
			throw error(trees, type, "Inheritance and generic models are not supported yet");
		}

		final List<Field> fields = new ArrayList<>();
		final Set<String> keys = new HashSet<>();
		for (final Element member : type.getEnclosedElements()) {
			if (member.getAnnotation(Generate.class) != null) {
				throw error(trees, member, "Nested models are not supported");
			}
			if (member.getKind() != ElementKind.FIELD || member.getModifiers().contains(Modifier.STATIC)) {
				continue;
			}

			final VariableTree variable = (VariableTree) trees.getTree(member);
			if (variable.getInitializer() != null) {
				throw error(trees, member, "Explicit initializers are not supported yet");
			}
			final Scalar scalar = Arrays.stream(Scalar.values()).filter(value -> value.javaType.equals(member.asType().toString()))
					.findFirst().orElseThrow(() -> error(trees, member, "Unsupported field type " + member.asType()));
			final String name = member.getSimpleName().toString();
			final SerializedName alias = member.getAnnotation(SerializedName.class);
			final String key = alias == null ? name : alias.value();
			if (key.isEmpty() || !keys.add(key)) {
				throw error(trees, member, "Empty or duplicate serialized key '" + key + "'");
			}
			fields.add(new Field(name, key, scalar, member.getAnnotation(Final.class) != null));
		}
		if (fields.isEmpty()) {
			throw error(trees, type, "No instance fields");
		}
		return new Model(outputPackage, specName.substring(0, specName.length() - 4) + "Base", List.copyOf(fields));
	}

	private static IllegalArgumentException error(Trees trees, Element element, String message) {
		final var path = trees.getPath(element);
		final var unit = path.getCompilationUnit();
		final long offset = trees.getSourcePositions().getStartPosition(unit, path.getLeaf());
		return new IllegalArgumentException("%s:%d:%d: %s: %s".formatted(unit.getSourceFile().getName(),
				unit.getLineMap().getLineNumber(offset), unit.getLineMap().getColumnNumber(offset), element.getSimpleName(), message));
	}
}
