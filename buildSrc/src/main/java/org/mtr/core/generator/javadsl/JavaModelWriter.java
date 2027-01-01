package org.mtr.core.generator.javadsl;

import org.mtr.core.generator.javadsl.CodecPlan.*;
import org.mtr.core.generator.javadsl.ModelIndex.Reference;
import org.mtr.core.generator.javadsl.ModelIndex.Representation;
import org.mtr.core.generator.javadsl.SpecGenerator.Field;
import org.mtr.core.generator.javadsl.SpecGenerator.Model;

import javax.lang.model.util.Elements;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.mtr.core.generator.javadsl.CodecPlan.Format.*;
import static org.mtr.core.generator.javadsl.ModelIndex.Representation.*;

/** Java structure and shared names. All format-specific choices come from the plan. */
final class JavaModelWriter {
	final CodecPlan plan;
	final Model model;
	final Layout layout;
	final boolean record;
	final JavaSource out = new JavaSource();
	private final Elements elements;
	private final EncodeWriter encoder;
	private final DecodeWriter decoder;

	static Map<String, String> render(CodecPlan plan, Elements elements, boolean relocated) {
		final Map<String, String> files = new TreeMap<>();
		for (final Model model : plan.layouts.keySet()) {
			final var writer = new JavaModelWriter(plan, model, elements);
			writer.render(relocated ? "org.mtr.libraries." : "");
			files.put(model.schemaName().replace('.', '/') + ".java", writer.out.toString());
		}
		return files;
	}

	private JavaModelWriter(CodecPlan plan, Model model, Elements elements) {
		this.plan = plan;
		this.model = model;
		this.elements = elements;
		layout = plan.layouts.get(model);
		record = plan.index.isRecord(model);
		encoder = new EncodeWriter(this);
		decoder = new DecodeWriter(this);
	}

	String key(Field field) {
		return elements.getConstantExpression(field.key());
	}

	String jsonLocation(Field field) {
		final String name = model.businessName();
		return elements.getConstantExpression(name.substring(name.lastIndexOf('.') + 1) + "." + field.key());
	}

	String type(Field field) {
		return plan.index.javaType(field);
	}

	static String join(Collection<Field> fields, Function<Field, String> expression) {
		return fields.stream().map(expression).collect(Collectors.joining(", "));
	}

	static String input(Format format) {
		return format == JSON ? "JsonObject" : "MessageUnpacker";
	}

	static String container(Reference ref) {
		return ref.representation() == BUSINESS ? ref.model().schemaName() : ref.javaType();
	}

	Body body(Representation representation, Format format, boolean read) {
		return plan.methods.get(new Method(new Reference(model, representation), format, read));
	}

	boolean optional(Field field) {
		final Reference ref = plan.index.reference(field);
		return !field.fixed() && ref != null && !plan.index.isRecord(ref.model());
	}

	String initial(Field field, boolean reading) {
		if (field.type().collection()) return "new " + field.type().container() + "()";
		final Reference ref = plan.index.reference(field);
		if (ref != null) {
			return plan.index.isRecord(ref.model()) && plan.index.hasDefault(ref.model()) ? ref.javaType() + ".DEFAULT" : "null";
		}
		if (reading && field.policy() != null) return field.fallback();
		if (field.initial() != null) return field.initial();
		return reading ? field.fallback() : field.type().defaultValue();
	}

	private void render(String prefix) {
		out.line("package " + model.packageName() + ";\n");
		final var methods = plan.methods.keySet().stream().filter(m -> m.target().model() == model).toList();
		final Body networkConstructor = plan.networkConstructors.get(model);
		if (layout.fields().stream().anyMatch(field -> field.type().map())) out.line("import org.mtr.core.serializer.StringMapCodec;");
		if (networkConstructor != null || encoder.needsHook(ALL_SAVED) || methods.stream().anyMatch(m -> m.format() != JSON)) {
			out.line("import java.io.IOException;");
			out.line("import org.mtr.core.serializer.MessagePackReadChecks;");
			out.line("import " + prefix + "org.msgpack.core.MessageUnpacker;");
			out.line("import " + prefix + "org.msgpack.core.MessagePacker;");
		}
		if (methods.stream().anyMatch(m -> m.format() == JSON) || encoder.needsHook(JSON)) {
			if (methods.stream().anyMatch(m -> m.format() == JSON && m.read())) out.line("import org.mtr.core.serializer.JsonReadChecks;");
			out.line("import " + prefix + "com.google.gson.JsonArray;");
			out.line("import " + prefix + "com.google.gson.JsonElement;");
			out.line("import " + prefix + "com.google.gson.JsonObject;");
		}
		out.line("\n// Generated from a Java data model. Do not edit.");
		if (record) {
			out.open("public final class " + model.name());
			out.line("private " + model.name() + "() {}");
			methods(BUSINESS);
		} else {
			final String parent = model.superclass() == null ? "" : " extends " + model.superclass();
			final String interfaces = model.interfaces().isEmpty() ? "" : " implements " + String.join(", ", model.interfaces());
			out.open("public abstract class " + model.name() + parent + interfaces);
			for (final Field field : model.fields()) {
				if (!field.custom()) out.line("protected " + (field.fixed() ? "final " : "") + type(field) + " " + field.name() + ";");
			}
			constructor(false);
			constructor(true);
			if (networkConstructor != null) decoder.networkConstructor(networkConstructor);
			encoder.hooks();
			methods(BUSINESS);
			if (plan.roots.containsKey(model)) {
				layout.columns().forEach(encoder::column);
				decoder.root(plan.roots.get(model));
			}
			fields();
			if (model.request()) request();
		}
		out.close();
	}

	private void constructor(boolean reading) {
		final var parameters = model.parameters(reading);
		final String prefix = reading ? "final Fields $fields" + (parameters.isEmpty() ? "" : ", ") : "";
		out.member("protected " + model.name() + "(" + prefix + join(parameters, f -> "final " + type(f) + " " + f.name()) + ")");
		if (model.parent() != null) {
			final var parent = model.parent().parameters(reading);
			final String arguments = reading ? "$fields" + (parent.isEmpty() ? "" : ", ") : "";
			out.line("super(" + arguments + join(parent, Field::name) + ");");
		}
		for (final Field field : model.fields()) {
			if (field.custom()) continue;
			final String value = parameters.contains(field) ? field.name() : reading ? "$fields." + field.name() : initial(field, false);
			out.line("this." + field.name() + " = " + value + ";");
		}
		out.close();
	}

	private void fields() {
		out.member("public static class Fields" + (model.parent() == null ? "" : " extends " + model.parent().schemaName() + ".Fields"));
		final var local = model.fields().stream().filter(f -> !f.context()).toList();
		for (final Field field : local) out.line("public " + type(field) + " " + field.name() + ";");
		out.member("public Fields()");
		for (final Field field : local) out.line("this." + field.name() + " = " + initial(field, true) + ";");
		out.close();
		if (layout.fields().stream().noneMatch(Field::custom)) {
			out.member("public Fields(final " + model.name() + " source)");
			if (model.parent() != null) out.line("super(source);");
			for (final Field field : local) out.line("this." + field.name() + " = source." + field.name() + ";");
			out.close();
		}
		methods(FIELDS);
		out.close();
	}

	private void request() {
		out.member("public record Request(" + join(layout.request(), f -> type(f) + " " + f.name()) + ")");
		out.member("public Request(final " + model.name() + " source)");
		out.line("this(" + join(layout.request(), f -> "source." + f.name()) + ");");
		out.close();
		methods(REQUEST);
		out.close();
		applyRequestFields();
	}

	private void applyRequestFields() {
		out.javadoc(
				"Applies editable request fields in place. Identity and fixed values stay unchanged.",
				"Collections retain their identity. The receiver takes ownership of mutable request elements.",
				"<p>Override as public to allow in-place edits. Validate before calling super and",
				"return false without changes to reject. Run follow-up work only if super succeeds.",
				"The caller publishes new entities and reports edits only on success. There is no rollback.",
				"@param request an exclusively owned edit for this entity",
				"@return true if accepted, including an edit that leaves all values unchanged"
		);
		out.open("protected boolean applyRequestFields(final Request request)");
		for (final Field field : layout.request()) {
			if (field.id()) continue;
			final String target = "this." + field.name();
			final String source = "request." + field.name() + "()";
			// Collection references are final, but their contents are editable.
			if (field.type().collection()) {
				final String copy = field.type().map() ? "putAll" : "addAll";
				out.open("if (" + target + " != " + source + ")");
				out.line(target + ".clear();");
				out.line(target + "." + copy + "(" + source + ");");
				out.close();
			} else if (!field.fixed()) {
				out.line(target + " = " + source + ";");
			}
		}
		out.line("return true;");
		out.close();
	}

	private void methods(Representation representation) {
		final Reference ref = new Reference(model, representation);
		for (final Format format : Format.values()) {
			final Body write = body(representation, format, false);
			final Body read = body(representation, format, true);
			if (write != null) encoder.method(new Method(ref, format, false), write);
			if (read != null) decoder.method(new Method(ref, format, true), read);
		}
	}
}
