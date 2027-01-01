package org.mtr.core.serializer;

import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;
import org.msgpack.core.MessagePack;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class StringMapCodecTest {

	@Test
	void orderedMapsRoundTripKeysInInsertionOrder() throws IOException {
		final Map<String, String> source = new LinkedHashMap<>();
		source.put("z", "last alphabetically");
		source.put("a", "first alphabetically");
		for (final Map<String, String> target : List.<Map<String, String>>of(
				new LinkedHashMap<>(), new Object2ObjectLinkedOpenHashMap<>(), new Object2ObjectArrayMap<>())) {
			roundTrip(source, target);
			assertEquals(List.of("z", "a"), List.copyOf(target.keySet()));
			target.clear();
			StringMapCodec.decodeJson(StringMapCodec.encodeJson(source), target, "test");
			assertEquals(source, target);
			assertEquals(List.of("z", "a"), List.copyOf(target.keySet()));
		}
	}

	@Test
	void arrayMapLimitDoesNotRestrictHashMaps() throws IOException {
		final var small = new Object2ObjectArrayMap<String, String>();
		for (int i = 0; i < 1024; i++) small.put(Integer.toString(i), "value");
		roundTrip(small, new Object2ObjectArrayMap<>());
		small.put("extra", "value");
		assertThrows(IllegalArgumentException.class, () -> StringMapCodec.encodeJson(small));
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			assertThrows(IllegalArgumentException.class, () -> StringMapCodec.encode(out, small));
			out.packMapHeader(small.size());
			try (final var in = MessagePack.newDefaultUnpacker(out.toByteArray())) {
				// An oversized header alone must fail before decoding any key.
				final IOException error = assertThrows(IOException.class, () -> StringMapCodec.decode(in, new Object2ObjectArrayMap<>()));
				assertTrue(error.getMessage().contains("1025"));
			}
		}
		roundTrip(new Object2ObjectOpenHashMap<>(small), new Object2ObjectOpenHashMap<>());
	}

	@Test
	void duplicateKeysAreRejected() throws IOException {
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			out.packMapHeader(2).packString("key").packString("first").packString("key").packString("second");
			try (final var in = MessagePack.newDefaultUnpacker(out.toByteArray())) {
				assertThrows(IOException.class, () -> StringMapCodec.decode(in, new Object2ObjectArrayMap<>()));
			}
		}
	}

	@Test
	void jsonImportSkipsMalformedEntries() {
		final var target = new Object2ObjectOpenHashMap<String, String>();
		StringMapCodec.decodeJson(JsonParser.parseString("""
				{"name":"value","missing":null,"nested":{},"other":"valid"}
				"""), target, "test");
		assertEquals(Map.of("name", "value", "other", "valid"), target);
	}

	private static void roundTrip(Map<String, String> source, Map<String, String> target) throws IOException {
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			StringMapCodec.encode(out, source);
			try (final var in = MessagePack.newDefaultUnpacker(out.toByteArray())) {
				StringMapCodec.decode(in, target);
				MessagePackReadChecks.requireEnd(in);
				assertEquals(source, target);
			}
		}
	}
}
