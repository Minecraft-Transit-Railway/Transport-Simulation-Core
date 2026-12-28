package org.mtr.core.generator.javadsl;

import com.sun.source.tree.*;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;
import org.mtr.core.generator.javadsl.SpecGenerator.ValueType;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import java.util.List;
import java.util.Map;

import static org.mtr.core.generator.javadsl.SpecGenerator.error;

/** Resolve types by symbol, including references whose business classes do not exist yet. */
final class ModelTypes {
	private static final Map<String, String> LISTS = Map.of(
			"booleans.BooleanArrayList", "boolean",
			"ints.IntArrayList", "int",
			"longs.LongArrayList", "long",
			"doubles.DoubleArrayList", "double");

	private ModelTypes() {
	}

	static ValueType resolve(Element member, Trees trees) {
		final TypeMirror type = member.asType();
		if (type instanceof DeclaredType declared) {
			final String raw = ((TypeElement) declared.asElement()).getQualifiedName().toString();
			final String prefix = raw.startsWith("org.mtr.libraries.") ? "org.mtr.libraries.it.unimi.dsi.fastutil." : "it.unimi.dsi.fastutil.";
			if (raw.startsWith(prefix)) {
				final String container = raw.substring(prefix.length());
				if (LISTS.containsKey(container)) {
					return new ValueType(raw, suffix(LISTS.get(container)), null, null, null, raw);
				}
				if (container.equals("objects.ObjectArrayList") && declared.getTypeArguments().size() == 1) {
					final ValueType item = single(member, declared.getTypeArguments().get(0), trees);
					if (item.enumeration() == null) {
						return new ValueType(raw + "<" + item.javaType() + ">", item.suffix(), null, null, item.reference(), raw + "<>");
					}
				}
			}
		}
		return single(member, type, trees);
	}

	private static String suffix(String name) {
		return Character.toUpperCase(name.charAt(0)) + name.substring(1);
	}

	private static ValueType single(Element member, TypeMirror type, Trees trees) {
		final String name = type.toString();
		final String fallback = switch (name) {
			case "boolean" -> "false";
			case "int", "long", "double" -> "0";
			case "java.lang.String" -> "\"\"";
			default -> null;
		};
		if (fallback != null) {
			return new ValueType(name, name.equals("java.lang.String") ? "String" : suffix(name), fallback, null, null, null);
		}
		if (type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement target) {
			if (target.getKind() == ElementKind.ENUM) {
				final String first = target.getEnclosedElements().stream().filter(e -> e.getKind() == ElementKind.ENUM_CONSTANT)
						.findFirst().orElseThrow(() -> error(trees, member, "Empty enum")).getSimpleName().toString();
				return new ValueType(name, "String", name + "." + first, target, null, null);
			}
			if (target.getAnnotation(Generate.class) != null && name.endsWith("Spec")) {
				return new ValueType(name.substring(0, name.length() - 4), "Child", null, null, target, null);
			}
			if (declared.getTypeArguments().isEmpty() && readerConstructor(target) != null) {
				return new ValueType(name, "Child", null, null, target, null);
			}
		}
		throw error(trees, member, "Unsupported field type " + type);
	}

	// Some legacy payloads (Passenger and Vehicle) deliberately use the reader-only overload.
	static List<String> readerConstructor(TypeElement type) {
		List<String> best = null;
		for (final var constructor : ElementFilter.constructorsIn(type.getEnclosedElements())) {
			final var params = constructor.getParameters();
			if (!constructor.getModifiers().contains(Modifier.PUBLIC) || params.isEmpty()
					|| !params.get(0).asType().toString().equals("org.mtr.core.serializer.ReaderBase")) {
				continue;
			}
			final var contexts = params.stream().skip(1).map(p -> p.asType().toString()).toList();
			if (contexts.isEmpty()) {
				return contexts;
			}
			if (contexts.size() == 1 && (contexts.get(0).equals("org.mtr.core.data.Data") || contexts.get(0).equals("org.mtr.resource.ResourceProvider"))) {
				best = contexts;
			}
		}
		return best;
	}

	static String initializer(Element member, ExpressionTree expression, ValueType type, Trees trees, Elements elements) {
		if (expression instanceof MethodInvocationTree call && call.toString().equals("new java.util.Random().nextLong()")
				&& member.getAnnotation(Final.class) != null && type.javaType().equals("long")) {
			return call.toString();
		}
		if (expression instanceof LiteralTree literal && literal.getValue() != null) {
			return elements.getConstantExpression(literal.getValue());
		}
		if (expression instanceof UnaryTree unary && unary.getKind() == Tree.Kind.UNARY_MINUS && unary.getExpression() instanceof LiteralTree) {
			return unary.toString();
		}
		final Element symbol = trees.getElement(new TreePath(trees.getPath(member), expression));
		if (symbol != null && symbol.getKind() == ElementKind.ENUM_CONSTANT && symbol.getEnclosingElement().equals(type.enumeration())) {
			return type.javaType() + "." + symbol.getSimpleName();
		}
		throw error(trees, member, "Expected a literal or enum constant initializer");
	}

	static String readDefault(Element member, String text, ValueType type, Trees trees, Elements elements) {
		if (type.enumeration() != null) {
			if (type.enumeration().getEnclosedElements().stream().anyMatch(e -> e.getKind() == ElementKind.ENUM_CONSTANT && e.getSimpleName().contentEquals(text))) {
				return type.javaType() + "." + text;
			}
		} else {
			try {
				switch (type.javaType()) {
					case "java.lang.String": return elements.getConstantExpression(text);
					case "boolean": if (text.equals("true") || text.equals("false")) return text;
						break;
					case "int": return elements.getConstantExpression(Integer.parseInt(text));
					case "long": return elements.getConstantExpression(Long.parseLong(text));
					case "double": return elements.getConstantExpression(Double.parseDouble(text));
				}
			} catch (NumberFormatException ignored) {
				// Report the model location below.
			}
		}
		throw error(trees, member, "Invalid @ReadDefault for " + type.javaType());
	}
}
