package org.mtr.core.generator.javadsl;

import org.mtr.core.generator.javadsl.SpecGenerator.Field;
import org.mtr.core.generator.javadsl.SpecGenerator.Model;

import javax.lang.model.util.Elements;
import java.util.stream.Collectors;

/** Compatibility output for the existing ReaderBase and WriterBase API. */
final class LegacyJavaWriter {

	private LegacyJavaWriter() {
	}

	static String render(Model model, Elements elements) {
		final StringBuilder source = new StringBuilder();
		source.append("package ").append(model.packageName()).append(";\n\n")
				.append("import org.mtr.core.serializer.ReaderBase;\n")
				.append("import org.mtr.core.serializer.SerializedDataBase;\n")
				.append("import org.mtr.core.serializer.WriterBase;\n\n")
				.append("// Generated from a Java data model. Do not edit.\n")
				.append("public abstract class ").append(model.name()).append(" implements SerializedDataBase {\n");

		final StringBuilder create = new StringBuilder();
		final StringBuilder read = new StringBuilder();
		final StringBuilder update = new StringBuilder();
		final StringBuilder write = new StringBuilder();
		final StringBuilder methods = new StringBuilder();
		final StringBuilder display = new StringBuilder("\t\treturn \"\"");
		for (final Field field : model.fields()) {
			final String name = field.name();
			final String key = elements.getConstantExpression(field.key());
			final String suffix = field.type().methodSuffix;
			final String fallback = field.type().fallback;
			source.append("\tprotected ").append(field.fixed() ? "final " : "").append(field.type().javaType).append(' ').append(name);
			if (!field.fixed() && field.type() == SpecGenerator.Scalar.STRING) {
				source.append(" = \"\"");
			}
			source.append(";\n");

			final String statement = "writerBase.write%s(%s, this.%s);\n".formatted(suffix, key, name);
			if (field.fixed()) {
				create.append("\t\tthis.%s = %s;\n".formatted(name, name));
				read.append("\t\tthis.%s = readerBase.get%s(%s, %s);\n".formatted(name, suffix, key, fallback));
				write.append("\t\t").append(statement);
			} else {
				final String method = "serialize" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
				update.append("\t\treaderBase.unpack%s(%s, value -> this.%s = value);\n".formatted(suffix, key, name));
				write.append("\t\t").append(method).append("(writerBase);\n");
				methods.append("\n\tprotected void ").append(method).append("(WriterBase writerBase) {\n\t\t").append(statement).append("\t}\n");
			}
			display.append("\n\t\t\t\t+ \"").append(name).append(": \" + this.").append(name).append(" + \"\\n\"");
		}
		final String parameters = model.fields().stream().filter(Field::fixed)
				.map(field -> "final " + field.type().javaType + " " + field.name()).collect(Collectors.joining(", "));
		return source.append("\n\tprotected ").append(model.name()).append('(').append(parameters).append(") {\n").append(create).append("\t}\n")
				.append("\n\tprotected ").append(model.name()).append("(final ReaderBase readerBase) {\n").append(read).append("\t}\n")
				.append("\n\t@Override\n\tpublic void updateData(ReaderBase readerBase) {\n").append(update).append("\t}\n")
				.append("\n\t@Override\n\tpublic void serializeData(WriterBase writerBase) {\n").append(write).append("\t}\n")
				.append("\n\t@Override\n\tpublic String toString() {\n").append(display).append(";\n\t}\n")
				.append(methods).append("}\n").toString();
	}
}
