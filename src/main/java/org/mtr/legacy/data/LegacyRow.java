package org.mtr.legacy.data;

import org.msgpack.core.MessageBufferPacker;
import org.msgpack.core.MessagePack;
import org.msgpack.core.MessageUnpacker;
import org.msgpack.value.Value;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.simulation.FileLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Predicate;

import static org.msgpack.value.ValueFactory.*;

/** The historical reader kept both spellings and let the last occurrence of a key win. */
final class LegacyRow {

	private final Map<String, Value> fields = new LinkedHashMap<>();

	static LegacyRow read(Path file) throws IOException {
		final LegacyRow row = new LegacyRow();
		try (final MessageUnpacker in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(Files.readAllBytes(file))) {
			// Some old writers left bytes from the previous, longer map at EOF.
			for (int remaining = MessagePackReadChecks.readMapSize(in); remaining > 0; remaining--) {
				final String key = in.unpackString();
				final Value raw = in.unpackValue();
				// The nested connection's transport_mode is the one camelCase field in its schema.
				final Value value = key.equals("rail_connections") && raw.isArrayValue()
						? newArray(raw.asArrayValue().list().stream().filter(Value::isMapValue).map(LegacyRow::connection).toList()) : raw;
				row.fields.put(key, value);
				if (key.contains("_")) {
					row.fields.put(camelCase(key), value);
				}
			}
		}
		return row;
	}

	private static Value connection(Value value) {
		final var builder = newMapBuilder();
		value.asMapValue().map().forEach((key, child) -> {
			builder.put(key, child);
			if (key.equals(newString("transport_mode"))) {
				builder.put(newString("transportMode"), child);
			}
		});
		return builder.build();
	}

	private static String camelCase(String key) {
		final String[] parts = key.split("_", -1);
		final StringBuilder name = new StringBuilder(parts[0]);
		for (int i = 1; i < parts.length; i++) {
			final String part = parts[i];
			if (!part.isEmpty()) {
				name.append(part.substring(0, 1).toUpperCase(Locale.ENGLISH)).append(part.substring(1));
			}
		}
		return name.toString();
	}

	boolean has(String key) {
		return fields.containsKey(key);
	}

	Value get(String key) {
		return fields.getOrDefault(key, newNil());
	}

	void remove(String key) {
		fields.remove(key);
	}

	OptionalInt integer(String key) {
		final Value value = get(key);
		return value.isIntegerValue() && value.asIntegerValue().isInIntRange() ? OptionalInt.of(value.asIntegerValue().asInt()) : OptionalInt.empty();
	}

	OptionalLong number(String key) {
		final Value value = get(key);
		return isLong(value) ? OptionalLong.of(value.asIntegerValue().asLong()) : OptionalLong.empty();
	}

	static boolean isLong(Value value) {
		return value.isIntegerValue() && value.asIntegerValue().isInLongRange();
	}

	List<Value> array(String key) {
		final Value value = get(key);
		return value.isArrayValue() ? value.asArrayValue().list() : List.of();
	}

	void filterArray(String key, Predicate<Value> keep) {
		if (has(key)) {
			fields.put(key, newArray(array(key).stream().filter(keep).toList()));
		}
	}

	/** Let the generated Fields reader own defaults and all unchanged fields. */
	<T> T decode(FileLoader.Decoder<T> decoder) throws IOException {
		try (final MessageBufferPacker out = MessagePack.newDefaultBufferPacker()) {
			out.packMapHeader(fields.size());
			for (final var entry : fields.entrySet()) {
				out.packString(entry.getKey()).packValue(entry.getValue());
			}
			try (final MessageUnpacker in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(out.toByteArray())) {
				return decoder.decode(in);
			}
		}
	}
}
