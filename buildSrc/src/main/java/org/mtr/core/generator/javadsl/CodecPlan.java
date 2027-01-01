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

	enum Direction { C2S, S2C }

	enum Format {
		ALL_SAVED("AllSaved"), JSON("Json"), NETWORK("Network");

		final String suffix;

		Format(String suffix) {
			this.suffix = suffix;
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

		List<Field> network(Reference ref) {
			return ref.representation() == REQUEST ? request : fields;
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
	final Map<Reference, EnumSet<Direction>> networkDirections = new LinkedHashMap<>();
	final Map<Method, Body> methods = new LinkedHashMap<>();
	final Set<Model> needsEmptySaved = new HashSet<>();
	final Map<Model, Root> roots = new LinkedHashMap<>();
	// The constructor consumes only the declared layer. Ancestors must be able to
	// forward the input even when they have no standalone network entry.
	final Map<Model, Body> networkConstructors = new LinkedHashMap<>();

	CodecPlan(ModelIndex index, Entrances entrances) {
		this.index = index;
		for (final Model model : index.models.values()) layouts.put(model, Layout.of(model));
		planNetwork(entrances);
		for (final Model model : layouts.keySet()) {
			if (model.savedTarget() != null) family(model, Format.ALL_SAVED, true, true);
			final var json = model.source().getAnnotation(GenerateJsonCodec.class);
			if (json != null) family(model, Format.JSON, json.value() != GenerateJsonCodec.Direction.DUMP, json.value() != GenerateJsonCodec.Direction.LOAD);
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
		methods.forEach(this::planConstruction);
		layouts.forEach((model, layout) -> {
			if (model.savedTarget() == null) return;
			final var fields = new Reference(model, FIELDS);
			final var contexts = new TreeSet<>(methods.get(new Method(fields, Format.ALL_SAVED, true)).contexts);
			model.parameters(true).forEach(f -> contexts.add(f.type().javaType()));
			final String key = layout.fields.stream().filter(Field::id).map(Field::name).findFirst().orElse("external");
			roots.put(model, new Root(model.savedTarget(), key, List.copyOf(contexts)));
		});
	}

	private void planConstruction(Method method, Body body) {
		final Model model = method.target.model();
		if (!method.read || method.target.representation() != BUSINESS || index.isRecord(model)) return;
		final Model parent = model.parent();
		if (parent != null && model.superclass().equals(parent.schemaName())) {
			final Body inherited = methods.get(new Method(new Reference(parent, BUSINESS), method.format, true));
			if (inherited != null && inherited.contexts.equals(body.contexts)) {
				throw index.error(model.source(), method.name() + " would hide an incompatible return type. Use @JavaExtends("
						+ parent.businessName() + ".class) or declare the data parent abstract");
			}
		}
		if (method.format != Format.NETWORK) return;
		for (Model layer = model; layer != null; layer = layer.parent()) {
			if (networkConstructors.containsKey(layer)) break;
			final Body part = new Body(layouts.get(layer).fields);
			layer.parameters(true).forEach(f -> part.contexts.add(f.type().javaType()));
			for (final Field field : part.fields) {
				final Method call = body.children.get(field);
				if (call == null) continue;
				part.children.put(field, call);
				part.contexts.addAll(methods.get(call).contexts);
			}
			networkConstructors.put(layer, part);
		}
	}

	// Validate each direction independently before sharing method bodies. A valid S2C
	// subtree must never let an edit request bypass a nested @NoC2S or DTO check.
	private void planNetwork(Entrances entrances) {
		final Set<Reference> roots = new LinkedHashSet<>();
		for (final Direction direction : Direction.values()) {
			for (final String name : direction == Direction.C2S ? entrances.c2s : entrances.s2c) {
				final Model model = index.models.get(name);
				if (model == null) throw new IllegalArgumentException("Unknown " + direction + " entry " + name);
				final Reference ref = new Reference(model, BUSINESS);
				validateNetwork(ref, direction, model.source(), name);
				roots.add(ref);
			}
		}
		for (final Model model : layouts.keySet()) {
			if (!model.request()) continue;
			final Reference ref = new Reference(model, REQUEST);
			validateNetwork(ref, Direction.C2S, model.source(), ref.javaType());
			roots.add(ref);
		}
		for (final Reference root : roots) {
			if (root.representation() == REQUEST) both(root, Format.NETWORK);
			else family(root.model(), Format.NETWORK, true, true);
		}
	}

	private void validateNetwork(Reference ref, Direction direction, Element origin, String path) {
		if (!networkDirections.computeIfAbsent(ref, ignored -> EnumSet.noneOf(Direction.class)).add(direction)) return;
		final Model model = ref.model();
		final String prefix = direction + " " + path + ": ";
		if (model.simulation()) throw index.error(origin, prefix + "Simulation type requires a Common network slot");
		if (direction == Direction.S2C && ref.representation() == REQUEST) throw index.error(origin, prefix + "Request is C2S only");
		if (direction == Direction.C2S && ref.representation() != REQUEST && model.request()) {
			throw index.error(origin, prefix + "Expected " + model.businessName() + ".Request");
		}
		if (ref.representation() == BUSINESS && !index.isRecord(model)) {
			// Fields exposes the same layout as the business value. Only construction differs.
			networkDirections.computeIfAbsent(new Reference(model, FIELDS), ignored -> EnumSet.noneOf(Direction.class)).add(direction);
		}
		for (final Field field : layouts.get(model).network(ref)) {
			final String slot = path + "." + field.name() + (field.type().list() ? "[]" : "");
			if (direction == Direction.C2S && field.noC2S()) {
				throw index.error(field.source(), direction + " " + slot + ": ordinary C2S requires complete values; found @NoC2S");
			}
			final Reference child = index.reference(field);
			if (child != null) validateNetwork(child, direction, field.source(), slot + " -> " + child.javaType());
		}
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
		if (format != Format.NETWORK && target.representation() == REQUEST) throw index.error(origin, prefix + "Request is C2S only");
		if (method.read && target.representation() == BUSINESS && (model.manual() || model.abstractModel())) {
			throw index.error(origin, prefix + "Cannot construct " + model.businessName() + "; use @UseFields or construct manually");
		}
		if (format == Format.JSON) {
			final var json = model.source().getAnnotation(GenerateJsonCodec.class);
			if (json != null && json.value() == (method.read ? GenerateJsonCodec.Direction.DUMP : GenerateJsonCodec.Direction.LOAD)) {
				throw index.error(origin, prefix + "JSON direction excluded by " + model.businessName());
			}
		}
		final var layout = layouts.get(model);
		final Body body = new Body(format == Format.NETWORK ? layout.network(target) : layout.saved);
		methods.put(method, body);
		if (target.representation() == BUSINESS && !index.isRecord(model)) {
			visit(new Method(new Reference(model, FIELDS), format, method.read), origin, path);
		}
		if (method.read && target.representation() == BUSINESS) {
			model.parameters(true).forEach(f -> body.contexts.add(f.type().javaType()));
		}
		if (method.read && format != Format.NETWORK) {
			for (final Field f : layout.fields) {
				if (f.policy() == null && f.fixed() && !f.type().collection() && f.initial() == null && f.source().getAnnotation(LoadDefault.class) == null) {
					throw index.error(f.source(), prefix + "No source for omitted final field " + f.name());
				}
			}
		}
		for (final Field field : body.fields) {
			final String slot = path + "." + field.name() + (field.type().list() ? "[]" : "");
			if (target.representation() == REQUEST && field.custom()) throw index.error(field.source(), slot + ": Request cannot extract virtual field; use @NoC2S");
			if (!method.read && field.custom() && target.representation() == BUSINESS) {
				if (format == Format.NETWORK) throw index.error(field.source(), slot + ": no network source for virtual field");
				body.hooks.add(field);
				continue;
			}
			final Reference child = index.reference(field);
			if (child == null) continue;
			if (method.read && format != Format.NETWORK && !field.type().list() && index.isRecord(child.model()) && !index.hasDefault(child.model())) {
				throw index.error(field.source(), slot + ": missing public static final " + child.javaType() + " DEFAULT");
			}
			if (method.read && format == Format.ALL_SAVED && field.fixed() && !field.type().list() && !index.isRecord(child.model())) {
				needsEmptySaved.add(child.model());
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
