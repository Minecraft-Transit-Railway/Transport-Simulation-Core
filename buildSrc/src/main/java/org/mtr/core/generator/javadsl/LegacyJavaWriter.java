package org.mtr.core.generator.javadsl;

import org.mtr.core.generator.javadsl.SpecGenerator.Field;
import org.mtr.core.generator.javadsl.SpecGenerator.Model;

import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import java.util.*;
import java.util.stream.Collectors;

/** Compatibility output for the existing ReaderBase and WriterBase API. */
final class LegacyJavaWriter {

	private LegacyJavaWriter() {
	}

	static String render(Model model, Elements elements, Map<TypeElement, Model> models) {
		final StringBuilder source = new StringBuilder();
		source.append("package ").append(model.packageName()).append(";\n\n")
				.append("import org.mtr.core.serializer.ReaderBase;\n")
				.append("import org.mtr.core.serializer.SerializedDataBase;\n")
				.append("import org.mtr.core.serializer.WriterBase;\n\n")
				.append("// Generated from a Java data model. Do not edit.\n");
		if (elements.getTypeElement("org.jspecify.annotations.NullMarked") != null) {
			source.append("@org.jspecify.annotations.NullMarked\n");
		}
		source.append("public abstract class ").append(model.name());
		if (model.superclass() != null) {
			source.append(" extends ").append(model.superclass());
		}
		final LinkedHashSet<String> interfaces = new LinkedHashSet<>(model.interfaces());
		interfaces.remove("SerializedDataBase");
		interfaces.remove("org.mtr.core.serializer.SerializedDataBase");
		if (model.parent() == null && !interfaces.contains("org.mtr.core.serializer.SerializedDataBaseWithId")) {
			interfaces.addFirst("SerializedDataBase");
		}
		if (!interfaces.isEmpty()) {
			source.append(" implements ").append(String.join(", ", interfaces));
		}
		source.append(" {\n");

		final StringBuilder create = constructor(model, false);
		final StringBuilder read = constructor(model, true);
		final StringBuilder update = new StringBuilder();
		final StringBuilder write = new StringBuilder();
		final StringBuilder methods = new StringBuilder();
		final StringBuilder display = new StringBuilder("\t\treturn ");
		if (model.parent() != null) {
			update.append("\t\tsuper.updateData(readerBase);\n");
			write.append("\t\tsuper.serializeData(writerBase);\n");
			display.append("super.toString()");
		} else {
			display.append("\"\"");
		}

		for (final Field field : model.fields()) {
			final String name = field.name();
			final String target = "this." + name;
			final var type = field.type();
			String declarationType = type.javaType();
			if (!field.fixed() && type.reference() != null) {
				final int separator = declarationType.lastIndexOf('.') + 1;
				declarationType = declarationType.substring(0, separator) + "@org.jspecify.annotations.Nullable " + declarationType.substring(separator);
			}
			source.append("\tprotected ").append(field.fixed() ? "final " : "").append(declarationType).append(' ').append(name);
			if (type.list()) {
				source.append(" = new ").append(type.container()).append("()");
			} else if (!field.fixed() && type.reference() != null) {
				source.append(" = getDefault").append(field.capitalized()).append("()");
				methods.append("\n\tprotected abstract %s getDefault%s();\n".formatted(declarationType, field.capitalized()));
			} else if (!field.fixed()) {
				source.append(" = ").append(field.initial() == null ? type.defaultValue() : field.initial());
			}
			source.append(";\n");
			if (field.context()) {
				create.append("\t\tthis.%s = %s;\n".formatted(name, name));
				read.append("\t\tthis.%s = %s;\n".formatted(name, name));
				continue;
			}

			final String key = elements.getConstantExpression(field.key());
			final String suffix = type.suffix();
			final Model child = models.get(type.reference());
			if (type.reference() != null && child == null) {
				for (final String context : ModelTypes.readerConstructor(type.reference())) {
					methods.append("\n\tprotected abstract %s %s();\n".formatted(context, parameterMethod(field, context)));
				}
			}
			final String statement;
			if (type.list()) {
				if (type.reference() == null) {
					update.append("\t\treaderBase.iterate%sArray(%s, %s::clear, %s::add);\n".formatted(suffix, key, target, target));
					statement = "final WriterBase.Array array = writerBase.writeArray(%s);\n\t\t%s.forEach(array::write%s);".formatted(key, target, suffix);
				} else {
					update.append("\t\treaderBase.iterateReaderArray(%s, %s::clear, value -> %s.add(%s));\n"
							.formatted(key, target, target, constructChild(model, field, child, "value")));
					statement = "writerBase.writeDataset(%s, %s);".formatted(target, key);
				}
			} else {
				if (field.fixed()) {
					final String initial = field.initial() == null ? name : field.initial();
					create.append("\t\t%s = %s;\n".formatted(target, initial));
					final String input = type.reference() == null ? "readerBase.get%s(%s, %s)".formatted(suffix, key, type.enumeration() == null ? field.fallback() : "\"\"")
							: constructChild(model, field, child, "readerBase.getChild(" + key + ")");
					read.append("\t\t%s = %s;\n".formatted(target, decode(field, input, field.fallback())));
				} else {
					if (!Objects.equals(field.fallback(), field.initial() == null ? type.defaultValue() : field.initial())) {
						read.append("\t\t%s = %s;\n".formatted(target, field.fallback()));
					}
					final String value = type.reference() == null ? decode(field, "value", type.defaultValue()) : constructChild(model, field, child, "value");
					update.append("\t\treaderBase.unpack%s(%s, value -> %s = %s);\n".formatted(suffix, key, target, value));
				}
				if (type.reference() == null) {
					statement = "writerBase.write%s(%s, %s%s);".formatted(suffix, key, target, type.enumeration() == null ? "" : ".toString()");
				} else {
					statement = "if (%s != null) {\n\t\t\t%s.serializeData(writerBase.writeChild(%s));\n\t\t}".formatted(target, target, key);
				}
			}

			if (field.fixed() && !type.list()) {
				write.append("\t\t").append(statement).append('\n');
			} else {
				final String method = "serialize" + field.capitalized();
				write.append("\t\t").append(method).append("(writerBase);\n");
				methods.append("\n\tprotected void ").append(method).append("(WriterBase writerBase) {\n\t\t").append(statement).append("\n\t}\n");
			}
			display.append("\n\t\t\t\t+ \"").append(name).append(": \" + this.").append(name).append(" + \"\\n\"");
		}
		return source.append(create).append("\t}\n").append(read).append("\t}\n")
				.append("\n\t@Override\n\tpublic void updateData(ReaderBase readerBase) {\n").append(update).append("\t}\n")
				.append("\n\t@Override\n\tpublic void serializeData(WriterBase writerBase) {\n").append(write).append("\t}\n")
				.append("\n\t@Override\n\tpublic String toString() {\n").append(display).append(";\n\t}\n")
				.append(methods).append("}\n").toString();
	}

	private static StringBuilder constructor(Model model, boolean reader) {
		final StringJoiner parameters = new StringJoiner(", ");
		if (reader) {
			parameters.add("final ReaderBase readerBase");
		}
		model.parameters(reader).forEach(field -> parameters.add("final " + field.type().javaType() + " " + field.name()));
		final StringBuilder result = new StringBuilder("\n\tprotected " + model.name() + "(" + parameters + ") {\n");
		if (model.parent() != null) {
			final StringJoiner arguments = new StringJoiner(", ");
			if (reader) {
				arguments.add("readerBase");
			}
			model.parent().parameters(reader).forEach(field -> arguments.add(field.name()));
			result.append("\t\tsuper(").append(arguments).append(");\n");
		}
		return result;
	}

	private static String parameterMethod(Field field, String context) {
		return field.name() + context.substring(context.lastIndexOf('.') + 1) + "Parameter";
	}

	private static String constructChild(Model owner, Field field, Model child, String reader) {
		if (child == null) {
			final var target = field.type().reference();
			final String arguments = ModelTypes.readerConstructor(target).stream()
					.map(context -> ", " + parameterMethod(field, context) + "()").collect(Collectors.joining());
			return "new " + target.getQualifiedName() + "(" + reader + arguments + ")";
		}
		final String arguments = child.parameters(true).stream()
				.map(required -> ", " + (field.fixed() && !field.type().list() ? "" : "this.") + owner.matchingContexts(required).get(0).name())
				.collect(Collectors.joining());
		final String type = field.type().reference().getQualifiedName().toString();
		return "new " + type.substring(0, type.length() - 4) + "(" + reader + arguments + ")";
	}

	private static String decode(Field field, String input, String fallback) {
		return field.type().enumeration() == null ? input : "org.mtr.core.tool.EnumHelper.valueOf(" + fallback + ", " + input + ")";
	}
}
