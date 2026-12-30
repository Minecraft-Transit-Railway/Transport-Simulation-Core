package org.mtr.core.simulation;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import lombok.extern.log4j.Log4j2;
import org.mtr.legacy.data.Migration40001;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** One manifest per dimension. Only the mtr namespace belongs to Core. */
@Log4j2
final class SaveDataMigration {

	private static final int MANIFEST_SCHEMA_VERSION = 1;
	private static final int TSC_SCHEMA_VERSION = 40001;
	private static final String SCHEMA_VERSION = "schemaVersion";
	private static final String NAMESPACES = "namespaces";
	private static final String TSC_NAMESPACE_KEY = "mtr";

	private SaveDataMigration() {
	}

	static Path prepareDimension(Path root, String dimension) {
		prepare(root, dimension);
		return root.resolve(dimension);
	}

	static void prepare(Path root, String... dimensions) {
		final Map<Path, JsonObject> pending = new LinkedHashMap<>();
		// Check every version before changing even the first dimension.
		for (final String dimension : dimensions) {
			final Path file = root.resolve(dimension).resolve("manifest.json");
			try {
				final JsonObject manifest = read(file);
				final int version = version(manifest.getAsJsonObject(NAMESPACES).getAsJsonObject(TSC_NAMESPACE_KEY), TSC_NAMESPACE_KEY, TSC_SCHEMA_VERSION);
				if (version == 0) {
					pending.put(file, manifest);
				} else if (version != TSC_SCHEMA_VERSION) {
					throw new IOException("No mtr migration from version " + version);
				}
			} catch (IOException | RuntimeException e) {
				throw new IllegalStateException("Cannot open " + file + ": " + e.getMessage(), e);
			}
		}

		pending.forEach((file, manifest) -> {
			try {
				final Path directory = file.getParent();
				log.info("Upgrading {} to mtr schema {}", directory, TSC_SCHEMA_VERSION);
				Migration40001.migrate(directory);
				manifest.getAsJsonObject(NAMESPACES).getAsJsonObject(TSC_NAMESPACE_KEY).addProperty(SCHEMA_VERSION, TSC_SCHEMA_VERSION);
				final String json = new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(manifest);
				FileLoader.replaceFile(file, out -> out.write(json.getBytes(StandardCharsets.UTF_8)));
			} catch (IOException | RuntimeException e) {
				throw new IllegalStateException("Migration failed in " + file.getParent() + ": " + e.getMessage(), e);
			}
		});
	}

	private static JsonObject read(Path file) throws IOException {
		try (final JsonReader reader = new JsonReader(Files.newBufferedReader(file))) {
			final JsonObject manifest = readObject(reader);
			if (reader.peek() != JsonToken.END_DOCUMENT || version(manifest, "manifest", MANIFEST_SCHEMA_VERSION) != MANIFEST_SCHEMA_VERSION) {
				throw new IOException("Invalid manifest");
			}
			if (!manifest.has(NAMESPACES) || !manifest.getAsJsonObject(NAMESPACES).has(TSC_NAMESPACE_KEY)) {
				throw new IOException("Missing namespaces.mtr");
			}
			return manifest;
		} catch (NoSuchFileException missing) {
			final JsonObject manifest = new JsonObject();
			manifest.addProperty(SCHEMA_VERSION, MANIFEST_SCHEMA_VERSION);
			final JsonObject namespaces = new JsonObject();
			final JsonObject mtr = new JsonObject();
			mtr.addProperty(SCHEMA_VERSION, 0);
			namespaces.add(TSC_NAMESPACE_KEY, mtr);
			manifest.add(NAMESPACES, namespaces);
			return manifest;
		}
	}

	// A duplicate version must never hide a newer one. Preserve other mods' entries verbatim as JSON values.
	private static JsonObject readObject(JsonReader reader) throws IOException {
		final JsonObject object = new JsonObject();
		reader.beginObject();
		while (reader.hasNext()) {
			final String key = reader.nextName();
			if (object.has(key)) {
				throw new IOException("Duplicate manifest key " + key);
			}
			object.add(key, reader.peek() == JsonToken.BEGIN_OBJECT ? readObject(reader) : JsonParser.parseReader(reader));
		}
		reader.endObject();
		return object;
	}

	private static int version(JsonObject object, String name, int supported) throws IOException {
		final JsonElement value = object.get(SCHEMA_VERSION);
		if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
			throw new IOException("Missing or invalid " + name + " schemaVersion");
		}
		final int version = value.getAsBigDecimal().intValueExact();
		if (version > supported) {
			throw new IOException(name + " version " + version + " is newer than supported version " + supported);
		}
		return version;
	}
}
