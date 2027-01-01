package org.mtr.core.generator.javadsl;

import org.mtr.core.generator.javadsl.CodecPlan.*;
import org.mtr.core.generator.javadsl.ModelIndex.Reference;
import org.mtr.core.generator.javadsl.SpecGenerator.Field;
import org.mtr.core.generator.javadsl.SpecGenerator.Model;

import java.util.*;
import java.util.stream.Collectors;

import static org.mtr.core.generator.javadsl.CodecPlan.Format.*;
import static org.mtr.core.generator.javadsl.JavaModelWriter.*;
import static org.mtr.core.generator.javadsl.ModelIndex.Representation.*;

final class DecodeWriter {
	private enum Destination { MEMBER, LOCAL, EXISTING }

	private final JavaModelWriter java;
	private final JavaSource out;
	private final Model model;

	DecodeWriter(JavaModelWriter java) {
		this.java = java;
		out = java.out;
		model = java.model;
	}

	// A child may consume a subset of its caller's contexts in a different order.
	private record Contexts(List<String> types) {
		Contexts(Body body) {
			this(List.copyOf(body.contexts));
		}

		String name(String type) {
			final int i = types.indexOf(type);
			if (i < 0) throw new IllegalStateException("Unbound context " + type);
			return "context" + i;
		}

		String parameters() {
			return types.stream().map(type -> ", final " + type + " " + name(type)).collect(Collectors.joining());
		}

		String pass(Body child) {
			return child.contexts.stream().map(type -> ", " + name(type)).collect(Collectors.joining());
		}

		String construct(Model child) {
			return child.parameters(true).stream().map(field -> ", " + name(field.type().javaType())).collect(Collectors.joining());
		}
	}

	void networkConstructor(Body body) {
		final var contexts = new Contexts(body);
		out.member("protected " + model.name() + "(final MessageUnpacker in" + contexts.parameters() + ") throws IOException");
		if (model.parent() != null) {
			final var parent = java.plan.networkConstructors.get(model.parent());
			out.line("super(in" + contexts.pass(parent) + ");");
		}
		for (final Field field : model.fields()) {
			if (field.context()) out.line("this." + field.name() + " = " + contexts.name(java.type(field)) + ";");
			else read(field, "this." + field.name(), NETWORK, body, contexts, Destination.MEMBER);
		}
		out.close();
	}

	void method(Method method, Body body) {
		final Format format = method.format();
		final var ref = method.target();
		final var contexts = new Contexts(body);
		final boolean record = java.record || ref.representation() == REQUEST;
		final boolean construct = !record && ref.representation() == BUSINESS;
		final String signature = "public static " + ref.javaType() + " " + method.name() + "(final " + input(format) + " in"
				+ contexts.parameters() + ")" + (format == JSON ? "" : " throws IOException");
		out.member((construct ? "@SuppressWarnings(\"deprecation\")\n\t" : "") + signature);
		if (format == NETWORK) {
			out.line("MessagePackReadChecks.expectArray(in, " + body.fields.size() + ");");
			if (construct) {
				out.line("return new " + ref.javaType() + "(in" + contexts.pass(body) + ");");
			} else {
				if (!record) out.line("final Fields result = new Fields();");
				for (final Field field : body.fields) {
					final String slot = slot(record, field);
					read(field, slot, format, body, contexts, record ? Destination.LOCAL : Destination.EXISTING);
				}
				out.line("return " + (record ? canonical(ref, body.fields) : "result") + ";");
			}
		} else if (construct) {
			final Body fields = java.body(FIELDS, format, true);
			out.line("return new " + ref.javaType() + "(Fields." + method.name() + "(in" + contexts.pass(fields) + ")" + contexts.construct(model) + ");");
		} else {
			if (record) {
				for (final Field field : java.layout.fields()) out.line(java.type(field) + " " + local(field) + " = " + java.initial(field, true) + ";");
			} else {
				out.line("final Fields result = new Fields();");
			}
			if (format == JSON) {
				for (final Field field : body.fields) {
					final String key = java.key(field);
					if (field.type().list()) {
						out.line("final JsonArray array_" + field.name() + " = JsonReadChecks.array(in.get(" + key + "), " + java.jsonLocation(field) + ");");
						out.open("if (array_" + field.name() + " != null)");
					} else {
						out.open("if (in.has(" + key + ") && !in.get(" + key + ").isJsonNull())");
					}
					read(field, slot(record, field), format, body, contexts, Destination.EXISTING);
					out.close();
				}
			} else if (record) {
				map(body, contexts, true, false);
			} else {
				out.line("readMap(in, result" + (java.plan.roots.containsKey(model) ? ", Column.ALL" : "") + contexts.pass(body) + ");");
			}
			defaultChildren(body, format, contexts, record);
			out.line("return " + (record ? canonical(ref, java.layout.fields()) : "result") + ";");
		}
		out.close();
		if (format == ALL_SAVED && ref.representation() == FIELDS) mapHelper(body, contexts);
	}

	private static String local(Field field) {
		return "value" + field.capitalized();
	}

	private static String slot(boolean record, Field field) {
		return record ? local(field) : "result." + field.name();
	}

	private static String canonical(Reference ref, List<Field> fields) {
		return "new " + ref.javaType() + "(" + join(fields, DecodeWriter::local) + ")";
	}

	private void mapHelper(Body body, Contexts contexts) {
		if (java.plan.needsEmptySaved.contains(model)) {
			final String args = contexts.types.stream().map(type -> "final " + type + " " + contexts.name(type)).collect(Collectors.joining(", "));
			out.member("public static Fields emptySaved(" + args + ")");
			out.line("final Fields result = new Fields();");
			defaultChildren(body, ALL_SAVED, contexts, false);
			out.line("return result;");
			out.close();
		}
		final boolean root = java.plan.roots.containsKey(model);
		if (root) {
			final String columns = java.layout.columns().keySet().stream().map(policy -> ", " + policy.name()).collect(Collectors.joining());
			out.line("private enum Column { ALL" + columns + " }");
		}
		out.member("private static void readMap(final MessageUnpacker in, final Fields result" + (root ? ", final Column column" : "")
				+ contexts.parameters() + ") throws IOException");
		map(body, contexts, false, root);
		out.close();
	}

	// Flatten the inherited slots into a single switch. Unknown and wrong-column
	// keys skip exactly one value. No rewind, second pass or intermediate Map.
	private void map(Body body, Contexts contexts, boolean record, boolean root) {
		out.open("for (int remaining = MessagePackReadChecks.readMapSize(in); remaining > 0; remaining--)");
		out.open("switch (in.unpackString())");
		for (final Field field : body.fields) {
			out.open("case " + java.key(field) + " ->");
			if (root) {
				out.open("if (column != Column.ALL" + (field.id() ? "" : " && column != Column." + field.policy()) + ")");
				out.line("in.skipValue();");
				out.line("continue;");
				out.close();
			}
			read(field, slot(record, field), ALL_SAVED, body, contexts, Destination.EXISTING);
			out.close();
		}
		out.line("default -> in.skipValue();");
		out.close();
		out.close();
	}

	void root(Root root) {
		final var contexts = new Contexts(root.contexts());
		final var parameters = new StringJoiner(", ");
		final var id = java.layout.saved().stream().filter(Field::id).findFirst();
		id.ifPresent(field -> parameters.add("final " + java.type(field) + " rowKey"));
		final var columns = java.layout.columns().keySet();
		for (final var policy : columns) parameters.add("final MessageUnpacker input" + policy.suffix());
		for (final String type : contexts.types) parameters.add("final " + type + " " + contexts.name(type));
		out.member("public static " + root.target() + " decodeSavedEntity(" + parameters + ") throws IOException");
		out.line("final Fields result = new Fields();");
		id.ifPresent(field -> out.line("result." + field.name() + " = rowKey;"));
		final Body body = java.body(FIELDS, ALL_SAVED, true);
		for (final var policy : columns) {
			final String input = "input" + policy.suffix();
			out.open("if (" + input + " != null)");
			out.line("Fields.readMap(" + input + ", result, Fields.Column." + policy + contexts.pass(body) + ");");
			out.line("MessagePackReadChecks.requireEnd(" + input + ");");
			out.close();
		}
		defaultChildren(body, ALL_SAVED, contexts, false);
		out.line("return new " + root.target() + "(result" + contexts.construct(model) + ");");
		out.close();
	}

	// A missing required child is an empty keyed value, not a freshly created
	// business object (its ID and read defaults may be different).
	private void defaultChildren(Body body, Format format, Contexts contexts, boolean record) {
		for (final Field field : body.fields) {
			final Method child = body.children.get(field);
			if (child == null || !field.fixed() || field.type().list() || java.plan.index.isRecord(child.target().model())) continue;
			final String slot = slot(record, field);
			final String value;
			if (format == JSON) {
				value = container(child.target()) + ".decodeJson(new JsonObject()" + contexts.pass(java.plan.methods.get(child)) + ")";
			} else {
				final Model target = child.target().model();
				final var fields = new Method(new Reference(target, FIELDS), ALL_SAVED, true);
				final String args = java.plan.methods.get(fields).contexts.stream().map(contexts::name).collect(Collectors.joining(", "));
				final String empty = target.schemaName() + ".Fields.emptySaved(" + args + ")";
				value = child.target().representation() == FIELDS ? empty : "new " + target.businessName() + "(" + empty + contexts.construct(target) + ")";
			}
			out.line("if (" + slot + " == null) " + slot + " = " + value + ";");
		}
	}

	private void read(Field field, String target, Format format, Body body, Contexts contexts, Destination destination) {
		final String declaration = destination == Destination.LOCAL ? "final " + java.type(field) + " " : "";
		final boolean json = format == JSON;
		final boolean list = field.type().list();
		final String element = list ? "item" : "in.get(" + java.key(field) + ")";
		if (field.type().collection()) {
			if (destination != Destination.EXISTING) out.line(declaration + target + " = " + java.initial(field, true) + ";");
			else if (format == ALL_SAVED) out.line(target + ".clear();");
			if (field.type().map()) {
				out.line(json ? "StringMapCodec.decodeJson(" + element + ", " + target + ", " + java.jsonLocation(field) + ");"
						: "StringMapCodec.decode(in, " + target + ");");
				return;
			}
			if (json) {
				out.open("for (int index = 0; index < array_" + field.name() + ".size(); index++)");
				out.line("final JsonElement item = array_" + field.name() + ".get(index);");
			} else {
				out.open("for (int count = MessagePackReadChecks.readArraySize(in); count > 0; count--)");
			}
		}
		final Method child = body.children.get(field);
		String value;
		if (child != null) {
			final String argument = json ? element + ".getAsJsonObject()" : "in";
			value = container(child.target()) + "." + child.name() + "(" + argument + contexts.pass(java.plan.methods.get(child)) + ")";
			if (!json && java.optional(field)) value = "in.tryUnpackNil() ? null : " + value;
		} else {
			final String suffix = field.type().suffix();
			if (json) {
				value = suffix.equals("Boolean") ? "JsonReadChecks.readBoolean(" + element + ")" : element + ".getAsJsonPrimitive().getAs" + suffix + "()";
			} else {
				value = "in.unpack" + suffix + "()";
			}
			if (field.type().enumeration() != null) {
				final String fallback = field.fixed() ? field.fallback() : field.type().defaultValue();
				value = switch (format) {
					case NETWORK -> field.type().javaType() + ".valueOf(" + value + ")";
					case ALL_SAVED -> "org.mtr.core.tool.EnumHelper.valueOf(" + fallback + ", " + value + ")";
					case JSON -> "JsonReadChecks.readEnum(" + fallback + ", " + value + ", " + java.jsonLocation(field) + ")";
				};
			}
		}
		// Resource packs can contain mixed or malformed values. Keep defaults for bad
		// properties and skip individual bad elements without losing the rest of a list.
		if (json) out.open("try");
		out.line(list ? target + ".add(" + value + ");" : declaration + target + " = " + value + ";");
		if (json) {
			out.close();
			out.open("catch (RuntimeException e)");
			out.line(list ? "JsonReadChecks.invalidElement(" + java.jsonLocation(field) + ", index, e);"
					: "JsonReadChecks.invalidField(" + java.jsonLocation(field) + ", e);");
			out.close();
		}
		if (list) out.close();
	}
}
