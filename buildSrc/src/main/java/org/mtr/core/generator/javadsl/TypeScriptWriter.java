package org.mtr.core.generator.javadsl;

import org.mtr.core.generator.javadsl.SpecGenerator.Field;
import org.mtr.core.generator.javadsl.SpecGenerator.Model;

import javax.lang.model.SourceVersion;
import java.util.*;
import java.util.stream.Collectors;

/** One DTO module per business package, matching the existing map and resource websites. */
final class TypeScriptWriter {
	private TypeScriptWriter() {
	}

	static String fileName(String name) {
		return Character.toLowerCase(name.charAt(0)) + name.substring(1);
	}

	static String render(Model model) {
		final Set<String> imports = new TreeSet<>();
		final StringBuilder body = new StringBuilder("\nexport class " + model.simpleName() + "DTO");
		if (model.parent() != null) {
			final String parent = model.parent().simpleName();
			imports.add(parent);
			body.append(" extends ").append(parent).append("DTO");
		}
		body.append(" {\n");
		final StringJoiner parameters = new StringJoiner(", ");
		final StringJoiner inherited = new StringJoiner(", ");
		for (final Field field : model.parameters(false)) {
			if (!field.context()) {
				parameters.add(field.name() + ": " + type(field, imports));
				if (!model.fields().contains(field)) {
					inherited.add(field.name());
				}
			}
		}
		final StringBuilder assignments = new StringBuilder();
		if (model.parent() != null) {
			assignments.append("\t\tsuper(").append(inherited).append(");\n");
		}
		for (final Field field : model.fields()) {
			if (field.context()) {
				continue;
			}
			final String key = SourceVersion.isIdentifier(field.key()) ? field.key() : quote(field.key());
			body.append("\n\tpublic ");
			if (field.type().collection() || field.fixed() && !model.editable()) {
				body.append("readonly ");
			}
			body.append(key).append(field.fixed() ? ": " : "?: ").append(type(field, imports));
			if (field.type().map()) {
				body.append(" = {}");
			} else if (field.type().list()) {
				body.append("[] = []");
			} else if (field.fixed()) {
				final String access = key.equals(field.key()) ? "." + key : "[" + key + "]";
				assignments.append("\t\tthis").append(access).append(" = ")
						.append(field.initial() == null ? field.name() : initial(field)).append(";\n");
			} else if (field.initial() != null) {
				body.append(" = ").append(initial(field));
			}
			body.append(";\n");
		}
		body.append("\n\tpublic constructor(").append(parameters).append(") {\n").append(assignments).append("\t}\n}\n");
		imports.remove(model.simpleName());
		final StringBuilder result = new StringBuilder();
		for (final String name : imports) {
			result.append("import {").append(name).append("DTO} from \"./").append(fileName(name)).append("\";\n");
		}
		return result.append(body).toString();
	}

	private static String type(Field field, Set<String> imports) {
		final var type = field.type();
		if (type.reference() != null) {
			final String raw = type.reference().getSimpleName().toString();
			final String name = type.reference().getAnnotation(Generate.class) == null ? raw : raw.substring(0, raw.length() - 4);
			imports.add(name);
			return name + "DTO";
		}
		if (type.enumeration() != null) {
			final TsEnum override = field.source().getAnnotation(TsEnum.class);
			return (override == null ? type.enumNames() : List.of(override.value())).stream()
					.map(TypeScriptWriter::quote).collect(Collectors.joining(" | "));
		}
		return switch (type.suffix()) {
			case "StringMap" -> "Record<string, string>";
			case "String" -> "string";
			case "Boolean" -> "boolean";
			case "Int", "Long", "Double" -> "number";
			default -> throw new IllegalArgumentException("No TypeScript type for " + field.name());
		};
	}

	private static String initial(Field field) {
		final String value = field.initial();
		if (field.type().enumeration() != null) {
			return quote(value.substring(value.lastIndexOf('.') + 1));
		}
		if (value.startsWith("new ")) {
			throw new IllegalArgumentException("Java-only initializer in DTO field " + field.name());
		}
		return value.replaceFirst("[LlFfDd]$", "");
	}

	private static String quote(String text) {
		return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"";
	}
}
