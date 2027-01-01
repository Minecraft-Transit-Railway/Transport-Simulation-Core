package org.mtr.core.serializer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import org.msgpack.core.MessagePacker;
import org.msgpack.core.MessageUnpacker;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;

/** Generated map fields own their implementation and iteration order. Decoders receive an empty map. */
public final class StringMapCodec {

	// Array maps compare every new key with all previous ones. Bound this work before reading entries.
	private static final int MAX_ARRAY_MAP_ENTRIES = 1024;

	private StringMapCodec() {
	}

	public static void encode(MessagePacker out, Map<String, String> values) throws IOException {
		checkSize(values);
		out.packMapHeader(values.size());
		for (final var entry : values.entrySet()) {
			out.packString(entry.getKey());
			out.packString(entry.getValue());
		}
	}

	public static void decode(MessageUnpacker in, Map<String, String> target) throws IOException {
		final int size = MessagePackReadChecks.readMapSize(in);
		if (tooLarge(target, size)) throw new IOException("Too many array map entries: " + size);
		for (int i = 0; i < size; i++) {
			if (target.put(in.unpackString(), in.unpackString()) != null) throw new IOException("Duplicate string map key");
		}
	}

	public static JsonObject encodeJson(Map<String, String> values) {
		checkSize(values);
		final JsonObject out = new JsonObject();
		values.forEach((key, value) -> out.addProperty(key, Objects.requireNonNull(value)));
		return out;
	}

	public static void decodeJson(JsonElement value, Map<String, String> target, String field) {
		if (!value.isJsonObject() || tooLarge(target, value.getAsJsonObject().size())) {
			JsonReadChecks.invalidField(field, new IllegalArgumentException("Expected a string map within size limits"));
			return;
		}
		for (final var entry : value.getAsJsonObject().entrySet()) {
			if (entry.getValue().isJsonPrimitive()) {
				target.put(entry.getKey(), entry.getValue().getAsString());
			} else {
				JsonReadChecks.invalidField(field + "." + entry.getKey(), new IllegalArgumentException("Expected a string"));
			}
		}
	}

	private static boolean tooLarge(Map<String, String> map, int size) {
		return size > MAX_ARRAY_MAP_ENTRIES && map instanceof Object2ObjectArrayMap<?, ?>;
	}

	private static void checkSize(Map<String, String> map) {
		if (tooLarge(map, map.size())) throw new IllegalArgumentException("Too many array map entries: " + map.size());
	}
}
