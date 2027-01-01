package org.mtr.core.generator.javadsl;

import com.sun.source.util.Trees;
import org.mtr.core.generator.javadsl.SpecGenerator.Field;
import org.mtr.core.generator.javadsl.SpecGenerator.Model;

import javax.lang.model.element.*;
import javax.lang.model.util.Elements;
import java.util.*;

/** The canonical declaration identifies a model even when javac resolved an inherited nested name. */
final class ModelIndex {
	enum Representation { BUSINESS, FIELDS, REQUEST }

	record Reference(Model model, Representation representation) {
		String javaType() {
			return switch (representation) {
				case BUSINESS -> model.businessName();
				case FIELDS -> model.schemaName() + ".Fields";
				case REQUEST -> model.schemaName() + ".Request";
			};
		}
	}

	// Names forbidden for record components by JLS 8.10.1.
	private static final Set<String> RESERVED_COMPONENTS = Set.of(
			"clone", "finalize", "getClass", "hashCode", "notify", "notifyAll", "toString", "wait");

	private final Trees trees;
	private final Elements elements;
	final Map<String, Model> models = new TreeMap<>();
	private final Map<String, Reference> symbols = new HashMap<>();
	private final Map<Field, Reference> references = new HashMap<>();

	ModelIndex(Trees trees, Elements elements, Collection<Model> declarations) {
		this.trees = trees;
		this.elements = elements;
		for (final Model model : declarations) {
			final var business = new Reference(model, Representation.BUSINESS);
			models.put(model.businessName(), model);
			register(model.businessName(), business);
			register(model.source().getQualifiedName().toString(), business);
			if (model.request()) register(model.schemaName() + ".Request", new Reference(model, Representation.REQUEST));
		}
		for (final Model model : models.values()) validate(model);
		final Set<Model> checked = new HashSet<>();
		for (final Model model : models.values()) checkDefaults(model, new HashSet<>(), checked);
	}

	IllegalArgumentException error(Element source, String message) {
		return SpecGenerator.error(trees, source, message);
	}

	private void register(String name, Reference type) {
		if (symbols.putIfAbsent(name, type) != null) throw error(type.model.source(), "Duplicate model symbol " + name);
	}

	boolean isRecord(Model model) {
		final var type = elements.getTypeElement(model.businessName());
		return type != null && type.getKind() == ElementKind.RECORD;
	}

	boolean hasDefault(Model model) {
		final var type = elements.getTypeElement(model.businessName());
		return type != null && type.getEnclosedElements().stream().anyMatch(e -> e.getKind() == ElementKind.FIELD
				&& e.getSimpleName().contentEquals("DEFAULT") && e.asType().toString().equals(model.businessName())
				&& e.getModifiers().containsAll(Set.of(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)));
	}

	Reference reference(Field field) {
		return references.get(field);
	}

	String javaType(Field field) {
		final var child = reference(field);
		if (child == null) return field.type().javaType();
		return field.type().list() ? field.type().container().replace("<>", "<" + child.javaType() + ">") : child.javaType();
	}

	private void validate(Model model) {
		final var source = model.source();
		if (model.savedTarget() != null && models.containsKey(model.savedTarget()) && !model.savedTarget().equals(model.businessName())) {
			throw error(source, "Saved target cannot be another model with a different layout: " + model.savedTarget());
		}
		if (model.request() && model.simulation()) throw error(source, "Declare @GenerateRequestDto on the Common layer");
		if (model.manual() && model.abstractModel()) throw error(source, "Abstract model cannot use @ManualDecodeConstruction");
		if (model.savedTarget() != null && model.savedTarget().equals(model.businessName()) && (model.abstractModel() || model.manual())) {
			throw error(source, "Saved root requires a concrete construction target");
		}
		for (Model ancestor = model.parent(); ancestor != null; ancestor = ancestor.parent()) {
			if (isRecord(ancestor)) throw error(source, "Cannot inherit record data from " + ancestor.businessName());
			if (model.request() && ancestor.request()) throw error(source, "Duplicate @GenerateRequestDto in inheritance chain");
			if (model.savedTarget() != null && ancestor.savedTarget() != null) throw error(source, "Duplicate @SavedEntity in inheritance chain");
		}
		final Set<String> contexts = new HashSet<>();
		for (final Field context : model.parameters(true)) {
			if (!contexts.add(context.type().javaType())) throw error(source, "Ambiguous constructor context " + context.type().javaType());
		}
		if (model.data().stream().filter(Field::id).count() > 1) throw error(source, "Multiple @Id fields");
		if (isRecord(model)) validateRecord(model);
		if (model.request()) {
			for (final Field field : model.data()) {
				if (!field.noC2S() && RESERVED_COMPONENTS.contains(field.name())) {
					throw error(field.source(), "Illegal Request record component " + field.name());
				}
			}
		}
		for (final Field field : model.fields()) {
			if (field.context()) continue;
			final Element member = field.source();
			if (field.policy() == null && member.getAnnotation(Save.class) != null) throw error(member, "@Save conflicts with @NoSave");
			if (field.policy() == SavePolicy.ALWAYS) throw error(member, "SavePolicy.ALWAYS is reserved");
			if (field.id() && (field.policy() != SavePolicy.TRACKED || field.custom() || field.type().collection() || field.type().reference() != null)) {
				throw error(member, "Expected a saved scalar @Id");
			}
			if (field.custom() && (field.policy() == null || field.initial() != null || member.getAnnotation(Final.class) != null)) {
				throw error(member, "@CustomEncode requires a saved field without initializer or @Final");
			}
			if (field.type().reference() == null) {
				if (field.useFields()) throw error(member, "@UseFields requires a model");
				continue;
			}
			final String name = field.type().reference().getQualifiedName().toString();
			Reference ref = symbols.get(name);
			if (ref == null) throw error(member, "Referenced model is missing from generation inputs: " + name);
			if (field.useFields()) {
				if (ref.representation != Representation.BUSINESS || isRecord(ref.model)) throw error(member, "No Fields representation for " + name);
				ref = new Reference(ref.model, Representation.FIELDS);
			}
			references.put(field, ref);
		}
	}

	private void validateRecord(Model model) {
		if (model.savedTarget() != null) throw error(model.source(), "Record markers do not provide root Fields for @SavedEntity");
		if (!model.interfaces().isEmpty() || model.parent() != null || model.request() || model.manual() || model.superclass() != null
				|| model.abstractModel() || !model.parameters(true).isEmpty() || model.fields().stream().anyMatch(f -> f.custom() || f.useFields())) {
			throw error(model.source(), "Record marker cannot use class inheritance, contexts, projections or manual construction");
		}
		final var components = elements.getTypeElement(model.businessName()).getRecordComponents();
		if (components.size() != model.fields().size()) throw error(model.source(), "Record component count mismatch");
		for (int i = 0; i < components.size(); i++) {
			final Field field = model.fields().get(i);
			final var component = components.get(i);
			if (!component.getSimpleName().contentEquals(field.name()) || !component.asType().toString().equals(field.type().javaType())) {
				throw error(field.source(), "Expected record component " + component.asType() + " " + component.getSimpleName() + " at index " + i);
			}
		}
	}

	// Missing fixed children create another default. A list or optional reference terminates the chain.
	private void checkDefaults(Model model, Set<Model> active, Set<Model> checked) {
		if (checked.contains(model)) return;
		active.add(model);
		for (final Field field : model.data()) {
			final var child = reference(field);
			if (child == null || !field.fixed() || field.type().list() || isRecord(child.model)) continue;
			if (active.contains(child.model)) throw error(field.source(), "Recursive fixed child construction");
			checkDefaults(child.model, active, checked);
		}
		active.remove(model);
		checked.add(model);
	}
}
