package org.mtr.core.generator.javadsl;

import org.mtr.core.generator.javadsl.CodecPlan.*;
import org.mtr.core.generator.javadsl.SpecGenerator.Field;

import java.util.List;

import static org.mtr.core.generator.javadsl.CodecPlan.Format.*;
import static org.mtr.core.generator.javadsl.JavaModelWriter.container;
import static org.mtr.core.generator.javadsl.ModelIndex.Representation.*;

/** Always select the nested writer statically. A subclass cannot enlarge the enclosing slot. */
final class EncodeWriter {
	private final JavaModelWriter java;
	private final JavaSource out;

	EncodeWriter(JavaModelWriter java) {
		this.java = java;
		out = java.out;
	}

	private boolean needsHook(Field field, Format format) {
		return field.custom() && java.plan.methods.entrySet().stream()
				.anyMatch(entry -> entry.getKey().format() == format && entry.getValue().hooks.contains(field));
	}

	boolean needsHook(Format format) {
		return java.model.fields().stream().anyMatch(f -> needsHook(f, format));
	}

	void hooks() {
		for (final Field field : java.model.fields()) {
			if (needsHook(field, ALL_SAVED)) out.line("protected abstract void encode" + field.capitalized() + "(MessagePacker out) throws IOException;");
			if (needsHook(field, JSON)) out.line("protected abstract JsonElement encode" + field.capitalized() + "Json();");
		}
	}

	void method(Method method, Body body) {
		final Format format = method.format();
		final boolean json = format == JSON;
		final String returns = json ? "JsonObject " : "void ";
		final String parameter = json ? "" : "final MessagePacker out";
		final String end = json ? ")" : ") throws IOException";
		final String writer = java.record ? method.name() : "write" + format.suffix;
		if (!java.record) {
			out.member("public " + returns + method.name() + "(" + parameter + end);
			out.line((json ? "return " : "") + writer + "(" + (json ? "" : "out, ") + "this);");
			out.close();
		}
		final String type = java.record ? java.model.businessName() : container(method.target());
		out.member("public static " + returns + writer + "(" + parameter + (json ? "" : ", ") + "final " + type + " value" + end);
		write(body, body.fields, format, "value.", java.record || method.target().representation() == REQUEST);
		out.close();
	}

	void column(SavePolicy policy, List<Field> fields) {
		out.member("public void encode" + policy.suffix() + "(final MessagePacker out) throws IOException");
		write(java.body(BUSINESS, ALL_SAVED, false), fields, ALL_SAVED, "this.", false);
		out.close();
	}

	private void write(Body body, List<Field> fields, Format format, String prefix, boolean record) {
		final boolean json = format == JSON;
		final String accessor = record ? "()" : "";
		if (json) {
			out.line("final JsonObject out = new JsonObject();");
		} else if (format == NETWORK) {
			out.line("out.packArrayHeader(" + fields.size() + ");");
		} else {
			final StringBuilder count = new StringBuilder(String.valueOf(fields.size()));
			for (final Field f : fields) {
				if (java.optional(f) && !body.hooks.contains(f)) count.append(" - (").append(prefix).append(f.name()).append(accessor).append(" == null ? 1 : 0)");
			}
			out.line("out.packMapHeader(" + count + ");");
		}
		for (final Field field : fields) {
			final String key = java.key(field);
			final String value = prefix + field.name() + accessor;
			final boolean hook = body.hooks.contains(field);
			final boolean optional = java.optional(field) && !hook;
			if (optional) out.open("if (" + value + " != null)");
			if (format == ALL_SAVED) out.line("out.packString(" + key + ");");
			if (hook) {
				final String call = prefix + "encode" + field.capitalized();
				out.line(json ? "out.add(" + key + ", " + call + "Json());" : call + "(out);");
			} else if (field.type().map()) {
				out.line(json ? "out.add(" + key + ", StringMapCodec.encodeJson(" + value + "));"
						: "StringMapCodec.encode(out, " + value + ");");
			} else if (field.type().list()) {
				if (json) {
					out.line("final JsonArray array" + field.capitalized() + " = new JsonArray();");
					out.line("out.add(" + key + ", array" + field.capitalized() + ");");
				} else {
					out.line("out.packArrayHeader(" + value + ".size());");
				}
				// FastUtil's primitive getters avoid boxing a long, int, double or boolean on every iteration.
				if (field.type().container().endsWith("<>")) {
					out.open("for (final var item : " + value + ")");
					value(field, "item", body.children.get(field), json);
				} else {
					out.open("for (int i = 0; i < " + value + ".size(); i++)");
					value(field, value + ".get" + field.type().suffix() + "(i)", null, json);
				}
				out.close();
			} else {
				value(field, value, body.children.get(field), json);
			}
			if (optional) {
				out.close();
				if (format == NETWORK) out.line("else out.packNil();");
			}
		}
		if (json) out.line("return out;");
	}

	private void value(Field field, String value, Method child, boolean json) {
		final String expression;
		if (child == null) {
			final String scalar = value + (field.type().enumeration() == null ? "" : ".name()");
			expression = json ? scalar : "out.pack" + field.type().suffix() + "(" + scalar + ")";
		} else {
			final String writer = java.plan.index.isRecord(child.target().model()) ? child.name() : "write" + child.format().suffix;
			expression = container(child.target()) + "." + writer + "(" + (json ? "" : "out, ") + value + ")";
		}
		if (!json) out.line(expression + ";");
		else if (field.type().list()) out.line("array" + field.capitalized() + ".add(" + expression + ");");
		else out.line("out." + (child == null ? "addProperty" : "add") + "(" + java.key(field) + ", " + expression + ");");
	}
}
