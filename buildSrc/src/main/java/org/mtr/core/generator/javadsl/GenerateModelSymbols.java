package org.mtr.core.generator.javadsl;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.tasks.*;

import javax.inject.Inject;
import javax.lang.model.element.Modifier;
import javax.tools.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Project the business API into declaration-only sources for dataModel. Parsing stops
 * before attribution so missing generated parents, Minecraft and Lombok are harmless.
 * Never add this directory to main.
 */
public abstract class GenerateModelSymbols extends DefaultTask {
	@InputFiles
	@PathSensitive(PathSensitivity.RELATIVE)
	public abstract ConfigurableFileCollection getBusinessSources();

	@OutputDirectory
	public abstract DirectoryProperty getOutputDirectory();

	@Inject
	protected abstract FileSystemOperations getFiles();

	@TaskAction
	public void generate() throws IOException {
		final var staging = getTemporaryDir().toPath().resolve("symbols");
		getFiles().delete(spec -> spec.delete(staging));
		Files.createDirectories(staging);
		final JavaCompiler compiler = Objects.requireNonNull(ToolProvider.getSystemJavaCompiler(), "A JDK is required");
		final var diagnostics = new DiagnosticCollector<JavaFileObject>();
		try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
			final var inputs = files.getJavaFileObjectsFromFiles(getBusinessSources().getFiles());
			final var task = (JavacTask) compiler.getTask(null, files, diagnostics, List.of("-proc:none"), null, inputs);
			for (final var unit : task.parse()) {
				if (unit.getPackageName() == null) {
					continue;
				}
				final String pkg = unit.getPackageName().toString();
				for (final Tree declaration : unit.getTypeDecls()) {
					if (!(declaration instanceof ClassTree type) || !type.getModifiers().getFlags().contains(Modifier.PUBLIC)) {
						continue;
					}
					final String body = projectType(pkg, type);
					if (body != null) {
						final var file = staging.resolve(pkg.replace('.', '/')).resolve(type.getSimpleName() + ".java");
						Files.createDirectories(file.getParent());
						Files.writeString(file, "package " + pkg + ";\n\n" + body);
					}
				}
			}
			for (final var diagnostic : diagnostics.getDiagnostics()) {
				if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
					throw new IllegalArgumentException(diagnostic.toString());
				}
			}
		}
		getFiles().sync(spec -> {
			spec.from(staging);
			spec.into(getOutputDirectory());
		});
	}

	private static String projectType(String pkg, ClassTree type) {
		final String name = type.getSimpleName().toString();
		if (type.getKind() == Tree.Kind.ENUM) {
			return enumSource(type);
		}
		final StringBuilder body = new StringBuilder();
		for (final Tree member : type.getMembers()) {
			if (member instanceof ClassTree nested && nested.getKind() == Tree.Kind.ENUM && nested.getModifiers().getFlags().contains(Modifier.PUBLIC)) {
				body.append(enumSource(nested));
			}
			if (!(member instanceof MethodTree method) || method.getReturnType() != null || !method.getModifiers().getFlags().contains(Modifier.PUBLIC)) {
				continue;
			}
			final var params = method.getParameters();
			if (params.isEmpty() || params.size() > 2 || !simple(params.get(0)).equals("ReaderBase")) {
				continue;
			}
			final String context = params.size() == 1 ? "" : switch (simple(params.get(1))) {
				case "Data" -> ", org.mtr.core.data.Data data";
				case "ResourceProvider" -> ", org.mtr.resource.ResourceProvider resourceProvider";
				default -> null;
			};
			if (context != null) {
				body.append("public ").append(name).append("(org.mtr.core.serializer.ReaderBase reader").append(context).append(") {}\n");
			}
		}
		if (body.isEmpty() && !Set.of("org.mtr.core.serializer.ReaderBase", "org.mtr.core.data.Data", "org.mtr.resource.ResourceProvider").contains(pkg + "." + name)) {
			return null;
		}
		return "public class " + name + " {\n" + body + "}\n";
	}

	private static String simple(VariableTree parameter) {
		final String type = parameter.getType().toString();
		return type.substring(type.lastIndexOf('.') + 1);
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
