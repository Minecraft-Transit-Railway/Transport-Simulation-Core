package org.mtr.core.serializer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import org.jspecify.annotations.Nullable;

import static java.lang.System.Logger.Level.DEBUG;
import static java.lang.System.Logger.Level.WARNING;

/** Diagnostics for tolerant JSON imports. Missing and null properties use their load defaults. */
public final class JsonReadChecks {

	// The shaded Core JAR can run without a provider for its relocated Log4j API.
	private static final System.Logger LOGGER = System.getLogger(JsonReadChecks.class.getName());

	private JsonReadChecks() {
	}

	@Nullable
	public static JsonArray array(@Nullable JsonElement value, String field) {
		if (value == null || value.isJsonNull()) {
			return null;
		}
		if (!value.isJsonArray()) {
			LOGGER.log(WARNING, "Expected a JSON array for " + field + ", using default");
			return null;
		}
		return value.getAsJsonArray();
	}

	public static boolean readBoolean(JsonElement value) {
		// Gson silently turns every unrecognised string into false.
		final String text = value.getAsJsonPrimitive().getAsString();
		if ("true".equalsIgnoreCase(text)) return true;
		if ("false".equalsIgnoreCase(text)) return false;
		throw new IllegalArgumentException("Expected true or false");
	}

	public static <T extends Enum<T>> T readEnum(T fallback, String name, String field) {
		try {
			return Enum.valueOf(fallback.getDeclaringClass(), name);
		} catch (IllegalArgumentException e) {
			warn("Unknown enum value '" + name + "' for " + field + ", using " + fallback.name(), e);
			return fallback;
		}
	}

	public static void invalidField(String field, RuntimeException cause) {
		warn("Failed to decode JSON field " + field + ", using default", cause);
	}

	public static void invalidElement(String field, int index, RuntimeException cause) {
		warn("Skipping invalid JSON element " + field + "[" + index + "]", cause);
	}

	private static void warn(String message, RuntimeException cause) {
		LOGGER.log(WARNING, message);
		LOGGER.log(DEBUG, message, cause);
	}
}
