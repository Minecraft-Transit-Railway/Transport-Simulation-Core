package org.mtr.core.generator.javadsl;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;

import javax.lang.model.element.Modifier;
import javax.tools.*;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/** Parse headers before attribution. No method bodies or business constructor signatures are projected. */
final class ModelSymbols {

	private ModelSymbols() {
	}

	static String generatedPackage(String pkg, List<String> roots) {
		final String root = roots.stream().filter(p -> pkg.equals(p) || pkg.startsWith(p + "."))
				.max(Comparator.comparingInt(String::length)).orElseThrow(() -> new IllegalArgumentException("Model package " + pkg + " must be within " + roots));
		return root + ".generated" + pkg.substring(root.length());
	}

	private record Source(CompilationUnitTree unit, ClassTree type) {
		String pkg() {
			return unit.getPackageName().toString();
		}

		String resolve(String name) {
			if (name.contains(".")) return name;
			return unit.getImports().stream().map(i -> i.getQualifiedIdentifier().toString())
					.filter(i -> i.endsWith("." + name)).findFirst().orElse(pkg() + "." + name);
		}

		AnnotationTree annotation(String name) {
			return type.getModifiers().getAnnotations().stream().filter(a -> {
				final String id = a.getAnnotationType().toString();
				return id.equals(name) || id.equals(Generate.class.getPackageName() + "." + name);
			}).findFirst().orElse(null);
		}

		String modelName() {
			return type.getSimpleName().toString().replaceFirst("Spec$", "");
		}

		String businessName(Set<String> businessTypes) {
			final AnnotationTree override = annotation("JavaClass");
			if (override == null) return pkg() + "." + modelName();
			if (override.getArguments().size() == 1) {
				ExpressionTree expression = override.getArguments().getFirst();
				if (expression instanceof AssignmentTree assignment) {
					expression = assignment.getExpression();
					if (assignment.getVariable().toString().equals("name") && expression instanceof LiteralTree literal
							&& literal.getValue() instanceof String name && SpecGenerator.qualifiedName(name)) {
						return name;
					}
				}
				if (expression instanceof MemberSelectTree literal && literal.getIdentifier().contentEquals("class")) {
					final String target = resolve(literal.getExpression().toString());
					if (!businessTypes.contains(target)) {
						throw new IllegalArgumentException(unit.getSourceFile().getName() + ": missing @JavaClass target " + target);
					}
					return target;
				}
			}
			throw new IllegalArgumentException(unit.getSourceFile().getName() + ": @JavaClass requires a class literal or a fully qualified name string");
		}
	}

	static Map<String, String> project(Collection<File> business, Collection<File> specs, List<String> roots) throws IOException {
		final var types = parse(business);
		final var declarations = parse(specs);
		final Map<String, String> output = new TreeMap<>();
		final Map<String, String> parents = new HashMap<>();
		for (final Source spec : declarations.values()) {
			if (spec.annotation("Generate") == null) continue;
			final String target = spec.businessName(types.keySet());
			final Source source = types.get(target);
			final String pkg = generatedPackage(spec.pkg(), roots);
			final String name = spec.modelName() + "Schema";
			final String schema = pkg + "." + name;
			if (parents.putIfAbsent(target, schema) != null) {
				throw new IllegalArgumentException(spec.unit.getSourceFile().getName() + ": duplicate business target " + target);
			}
			final boolean request = spec.annotation("GenerateRequestDto") != null;
			if (request && source != null && source.type.getMembers().stream().anyMatch(m -> m instanceof ClassTree c && c.getSimpleName().contentEquals("Request"))) {
				throw new IllegalArgumentException(source.unit.getSourceFile().getName() + ": Request already declared in " + target);
			}
			final Tree base = spec.type.getExtendsClause();
			final Source parent = base == null ? null : declarations.get(spec.resolve(base.toString()));
			final String inheritance = parent == null ? "" : " extends " + parent.businessName(types.keySet());
			output.put(schema, "package " + pkg + ";\n\npublic abstract class " + name + inheritance + " {\n"
					+ (request ? "\tpublic record Request() {}\n" : "") + "}\n");
			// A conventional model may precede its business class. A named target may be outside the scanned sources.
			if (source == null) {
				final int split = target.lastIndexOf('.');
				output.put(target, "package " + target.substring(0, split) + ";\n\npublic class " + target.substring(split + 1) + " extends " + schema + " {}\n");
			}
		}
		for (final var entry : types.entrySet()) {
			final Source source = entry.getValue();
			final ClassTree type = source.type;
			final String name = type.getSimpleName().toString();
			final String schema = parents.get(entry.getKey());
			final String code;
			if (type.getKind() == Tree.Kind.ENUM) {
				code = enumSource(type);
			} else if (type.getKind() == Tree.Kind.RECORD && schema != null) {
				code = recordSource(source);
			} else {
				final StringBuilder body = new StringBuilder();
				for (final Tree member : type.getMembers()) {
					if (member instanceof ClassTree nested && nested.getKind() == Tree.Kind.ENUM && nested.getModifiers().getFlags().contains(Modifier.PUBLIC)) {
						body.append(enumSource(nested));
					}
				}
				final String kind = type.getKind() == Tree.Kind.INTERFACE ? "interface" : "class";
				code = "public " + kind + " " + name + (schema == null ? "" : " extends " + schema) + " {\n" + body + "}\n";
			}
			if (output.putIfAbsent(entry.getKey(), "package " + source.pkg() + ";\n\n" + code) != null) {
				throw new IllegalArgumentException("Generated symbol collision: " + entry.getKey());
			}
		}
		return output;
	}

	private static Map<String, Source> parse(Collection<File> inputs) throws IOException {
		final Map<String, Source> result = new TreeMap<>();
		if (inputs.isEmpty()) return result;
		final var compiler = Objects.requireNonNull(ToolProvider.getSystemJavaCompiler(), "A JDK is required");
		final var diagnostics = new DiagnosticCollector<JavaFileObject>();
		try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
			final var task = (JavacTask) compiler.getTask(null, files, diagnostics, List.of("-proc:none", "--release", "21"), null, files.getJavaFileObjectsFromFiles(inputs));
			for (final var unit : task.parse()) {
				for (final Tree declaration : unit.getTypeDecls()) {
					if (declaration instanceof ClassTree type && unit.getPackageName() != null && type.getModifiers().getFlags().contains(Modifier.PUBLIC)) {
						final String key = unit.getPackageName() + "." + type.getSimpleName();
						if (result.putIfAbsent(key, new Source(unit, type)) != null) throw new IllegalArgumentException("Duplicate source type " + key);
					}
				}
			}
			for (final var diagnostic : diagnostics.getDiagnostics()) {
				if (diagnostic.getKind() == Diagnostic.Kind.ERROR) throw new IllegalArgumentException(diagnostic.toString());
			}
		}
		return result;
	}

	// In javac's parse tree record components are the only legal non-static fields.
	private static String recordSource(Source source) {
		final StringJoiner components = new StringJoiner(", ");
		final String name = source.type.getSimpleName().toString();
		String defaultField = "";
		for (final Tree member : source.type.getMembers()) {
			if (!(member instanceof VariableTree field)) continue;
			final var flags = field.getModifiers().getFlags();
			if (!flags.contains(Modifier.STATIC)) {
				components.add(field.getType() + " " + field.getName());
			} else if (field.getName().contentEquals("DEFAULT") && flags.containsAll(Set.of(Modifier.PUBLIC, Modifier.FINAL))
					&& source.resolve(field.getType().toString()).equals(source.pkg() + "." + name)) {
				defaultField = "public static final " + name + " DEFAULT = null;";
			}
		}
		final String header = components.toString();
		final var imports = new StringBuilder();
		for (final ImportTree item : source.unit.getImports()) {
			final String qualified = item.getQualifiedIdentifier().toString();
			final String simple = qualified.substring(qualified.lastIndexOf('.') + 1);
			if (!item.isStatic() && (simple.equals("*") || Arrays.asList(header.split("\\W+")).contains(simple))) imports.append(item);
		}
		return imports + "public record " + name + "(" + header + ") {" + defaultField + "}\n";
	}

	private static String enumSource(ClassTree type) {
		final String constants = type.getMembers().stream()
				.filter(member -> member instanceof VariableTree field && field.getInitializer() instanceof NewClassTree initializer
						&& initializer.getIdentifier().toString().equals(type.getSimpleName().toString())
						&& field.getModifiers().getFlags().containsAll(Set.of(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)))
				.map(member -> ((VariableTree) member).getName().toString()).collect(Collectors.joining(", "));
		return "public enum " + type.getSimpleName() + " { " + constants + " }\n";
	}
}
