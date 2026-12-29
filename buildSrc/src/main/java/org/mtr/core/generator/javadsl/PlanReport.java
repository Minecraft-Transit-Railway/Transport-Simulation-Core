package org.mtr.core.generator.javadsl;

import org.mtr.core.generator.javadsl.ModelIndex.Reference;
import org.mtr.core.generator.javadsl.SpecGenerator.Field;

import java.util.*;
import java.util.stream.Collectors;

/** Diffable inventory. Declaration order determines all slot numbers. */
final class PlanReport {
	private PlanReport() {
	}

	static Map<String, String> render(CodecPlan plan) {
		final Map<String, String> output = new TreeMap<>();
		for (final var entry : plan.layouts.entrySet()) {
			final var model = entry.getKey();
			final var layout = entry.getValue();
			final boolean record = plan.index.isRecord(model);
			final StringBuilder out = new StringBuilder("model " + model.businessName() + "\n");
			out.append("schema ").append(model.schemaName()).append(" kind=")
					.append(record ? "record" : model.abstractModel() ? "abstract" : model.manual() ? "manual" : "class")
					.append(" simulation=").append(model.simulation()).append('\n');
			out.append("construct ").append(names(record ? layout.fields() : model.parameters(false))).append('\n');
			if (!record) out.append("Fields shallowCopy=").append(layout.fields().stream().noneMatch(Field::custom)).append('\n');
			for (final Field field : layout.fields()) {
				final Reference child = plan.index.reference(field);
				final var type = field.type();
				final String java = child == null ? type.javaType() : type.list()
						? type.container().replace("<>", "<" + child.javaType() + ">") : child.javaType();
				out.append("  ").append(field.source().getEnclosingElement()).append('.').append(field.name())
						.append(" -> ").append(field.key()).append(" : ").append(java);
				if (field.id()) out.append(" id");
				if (field.custom()) out.append(" virtual");
				if (field.fixed()) out.append(" final");
				if (field.noC2S()) out.append(" noC2S");
				if (field.policy() == null) out.append(" noSave");
				if (field.initial() != null) out.append(" initial=").append(field.initial());
				if (child != null && !type.list() && plan.index.hasDefault(child.model())) out.append(" missing=").append(child.javaType()).append(".DEFAULT");
				if (field.fallback() != null) out.append(" missing=").append(field.fallback());
				if (type.enumeration() != null) out.append(" enum=").append(type.enumNames());
				out.append('\n');
			}
			if (plan.methods.keySet().stream().anyMatch(m -> m.target().model() == model && !m.format().network())) {
				line(out, "AllSaved", layout.saved());
			}
			if (model.request()) {
				out.append("Request shallowCopy=true\n");
				line(out, "Request", layout.request());
			}
			final var root = plan.roots.get(model);
			if (root != null) {
				out.append("decodeSavedEntity -> ").append(root.target()).append(" rowKey=").append(root.key())
						.append(" contexts=").append(root.contexts()).append('\n');
				layout.columns().forEach((policy, columns) -> line(out, switch (policy) {
					case TRACKED -> "encodeTracked";
					case TRACKED_DEFERRED -> "encodeTrackedDeferred";
					case ALWAYS_DEFERRED -> "encodeAlwaysDeferred";
					case ALWAYS -> "encodeAlways";
				}, columns));
			}
			plan.methods.forEach((method, body) -> {
				if (method.target().model() != model) return;
				out.append(method.target().representation()).append('.').append(method.name());
				if (method.read()) out.append(" -> ").append(method.target().javaType()).append(" contexts=").append(body.contexts);
				out.append(" slots=").append(names(body.fields));
				if (!body.hooks.isEmpty()) out.append(" hooks=").append(names(body.hooks));
				out.append('\n');
			});
			output.put(model.schemaName().replace('.', '/') + ".txt", out.toString());
		}
		return output;
	}

	private static void line(StringBuilder out, String label, List<Field> fields) {
		out.append(label).append('[').append(fields.size()).append("] ")
				.append(fields.stream().map(Field::key).collect(Collectors.joining(", "))).append('\n');
	}

	private static String names(List<Field> fields) {
		return fields.stream().map(Field::name).collect(Collectors.joining(", ", "[", "]"));
	}
}
