package org.mtr.core.generator.javadsl;

import org.mtr.core.generator.javadsl.ModelIndex.Reference;
import org.mtr.core.generator.javadsl.SpecGenerator.Field;
import org.mtr.core.generator.javadsl.SpecGenerator.Model;

import javax.lang.model.element.Element;
import java.util.*;

import static org.mtr.core.generator.javadsl.ModelIndex.Representation.*;

/** Method plans are keyed by the declared slot, never by the runtime class of its value. */
final class CodecPlan {
	record Entrances(List<String> c2s, List<String> s2c) {}

	enum Format {
		ALL_SAVED("AllSaved"), JSON("Json"), C2S("C2S"), S2C("S2C");

		final String suffix;

		Format(String suffix) {
			this.suffix = suffix;
		}

		boolean network() {
			return this == C2S || this == S2C;
		}
	}

	record Method(Reference target, Format format, boolean read) {
		String name() {
			return (read ? "decode" : "encode") + format.suffix;
		}
	}

	record Root(String target, String key, List<String> contexts) {}

	record Layout(List<Field> fields, List<Field> saved, List<Field> request, Map<SavePolicy, List<Field>> columns) {
		static Layout of(Model model) {
			final List<Field> fields = model.data();
			final List<Field> saved = fields.stream().filter(f -> f.policy() != null).toList();
			final List<Field> request = model.request() ? fields.stream().filter(f -> !f.noC2S()).toList() : List.of();
			final var result = new EnumMap<SavePolicy, List<Field>>(SavePolicy.class);
			if (model.savedTarget() != null) {
				for (final SavePolicy policy : SavePolicy.values()) {
					final var column = saved.stream().filter(f -> !f.id() && f.policy() == policy).toList();
					if (!column.isEmpty()) result.put(policy, column);
				}
			}
			return new Layout(fields, saved, request, Collections.unmodifiableMap(result));
		}

		List<Field> select(Method method) {
			if (method.target.representation() == REQUEST) return request;
			return method.format.network() ? fields : saved;
		}
	}

	static final class Body {
		final List<Field> fields;
		final Set<String> contexts = new TreeSet<>();
		final Map<Field, Method> children = new LinkedHashMap<>();
		final List<Field> hooks = new ArrayList<>();

		Body(List<Field> fields) {
			this.fields = fields;
		}
	}

	final ModelIndex index;
	final Map<Model, Layout> layouts = new LinkedHashMap<>();
	final Map<Method, Body> methods = new LinkedHashMap<>();
	final Map<Model, Root> roots = new LinkedHashMap<>();

	CodecPlan(ModelIndex index, Entrances entrances) {
		this.index = index;
		for (final Model model : index.models.values()) layouts.put(model, Layout.of(model));
		// Start at real envelopes first so diagnostics include their complete reference path.
		entrances.c2s.forEach(name -> network(name, Format.C2S));
		entrances.s2c.forEach(name -> network(name, Format.S2C));
		for (final Model model : layouts.keySet()) {
			if (model.request()) {
				both(new Reference(model, REQUEST), Format.C2S);
			}
			if (model.savedTarget() != null) family(model, Format.ALL_SAVED, true, true);
			final var json = model.source().getAnnotation(GenerateJsonCodec.class);
			if (json != null) family(model, Format.JSON, json.value() != GenerateJsonCodec.Direction.WRITE, json.value() != GenerateJsonCodec.Direction.READ);
		}
		// Complete both representations of every disk value. In particular, the vehicles
		// hook writes live Vehicles, but the stored array is read into Vehicle.Fields.
		final var diskModels = methods.keySet().stream().filter(m -> m.format == Format.ALL_SAVED)
				.map(m -> m.target.model()).distinct().toList();
		for (final Model model : diskModels) {
			// Common remains a usable declared disk value even when only the simulation subclass owns columns.
			for (Model layer = model; layer != null; layer = layer.parent()) {
				family(layer, Format.ALL_SAVED, true, true);
			}
		}
		// A nested Fields removes only its own construction context. Descendants still contribute.
		boolean changed;
		do {
			changed = false;
			for (final Body body : methods.values()) {
				for (final Method child : body.children.values()) changed |= body.contexts.addAll(methods.get(child).contexts);
			}
		} while (changed);
		layouts.forEach((model, layout) -> {
			if (model.savedTarget() == null) return;
			final var fields = new Reference(model, FIELDS);
			final var contexts = new TreeSet<>(methods.get(new Method(fields, Format.ALL_SAVED, true)).contexts);
			model.parameters(true).forEach(f -> contexts.add(f.type().javaType()));
			final String key = layout.fields.stream().filter(Field::id).map(Field::name).findFirst().orElse("external");
			roots.put(model, new Root(model.savedTarget(), key, List.copyOf(contexts)));
		});
	}

	private void network(String name, Format format) {
		final var model = index.models.get(name);
		if (model == null) throw new IllegalArgumentException("Unknown " + format + " entry " + name);
		family(model, format, true, true);
	}

	private void family(Model model, Format format, boolean read, boolean write) {
		final var business = new Reference(model, BUSINESS);
		if (write) visit(new Method(business, format, false), model.source(), model.businessName());
		if (read && !model.manual() && !model.abstractModel()) visit(new Method(business, format, true), model.source(), model.businessName());
		if (!index.isRecord(model)) {
			final var fields = new Reference(model, FIELDS);
			if (write) visit(new Method(fields, format, false), model.source(), fields.javaType());
			if (read) visit(new Method(fields, format, true), model.source(), fields.javaType());
		}
	}

	private void both(Reference ref, Format format) {
		for (final boolean read : List.of(false, true)) visit(new Method(ref, format, read), ref.model().source(), ref.javaType());
	}

	private void visit(Method method, Element origin, String path) {
		if (methods.containsKey(method)) return;
		final var target = method.target;
		final Model model = target.model();
		final var format = method.format;
		final String prefix = format + " " + path + ": ";
		if (format.network() && model.simulation()) throw index.error(origin, prefix + "Simulation type requires a Common network slot");
		if (format != Format.C2S && target.representation() == REQUEST) throw index.error(origin, prefix + "Request is C2S only");
		if (format == Format.C2S && target.representation() != REQUEST && model.request()) {
			throw index.error(origin, prefix + "Expected " + model.businessName() + ".Request");
		}
		if (method.read && target.representation() == BUSINESS && (model.manual() || model.abstractModel())) {
			throw index.error(origin, prefix + "Cannot construct " + model.businessName() + "; use @UseFields or construct manually");
		}
		final var layout = layouts.get(model);
		final Body body = new Body(layout.select(method));
		methods.put(method, body);
		if (method.read && target.representation() == BUSINESS) {
			model.parameters(true).forEach(f -> body.contexts.add(f.type().javaType()));
		}
		if (method.read && !format.network()) {
			for (final Field f : layout.fields) {
				if (f.policy() == null && f.fixed() && !f.type().list() && f.initial() == null && f.source().getAnnotation(ReadDefault.class) == null) {
					throw index.error(f.source(), prefix + "No source for omitted final field " + f.name());
				}
			}
		}
		for (final Field field : body.fields) {
			final String slot = path + "." + field.name() + (field.type().list() ? "[]" : "");
			if (format == Format.C2S && field.noC2S()) throw index.error(field.source(), slot + ": ordinary C2S requires complete values; found @NoC2S");
			if (target.representation() == REQUEST && field.custom()) throw index.error(field.source(), slot + ": Request cannot extract virtual field; use @NoC2S");
			if (!method.read && field.custom() && target.representation() == BUSINESS) {
				body.hooks.add(field);
				continue;
			}
			final Reference child = index.reference(field);
			if (child == null) continue;
			if (method.read && !format.network() && !field.type().list() && index.isRecord(child.model()) && !index.hasDefault(child.model())) {
				throw index.error(field.source(), slot + ": missing public static final " + child.javaType() + " DEFAULT");
			}
			final var call = new Method(child, format, method.read);
			body.children.put(field, call);
			visit(call, field.source(), slot + " -> " + child.javaType());
		}
	}

	Map<String, String> reports() {
		return PlanReport.render(this);
	}
}
