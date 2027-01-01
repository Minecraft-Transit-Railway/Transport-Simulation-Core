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
	private static final int LEGACY_VERSION = 40001;
	private static final String SCHEMA_VERSION = "schemaVersion";
	private static final String NAMESPACES = "namespaces";
	private static final String TSC_NAMESPACE_KEY = "mtr";

	private SaveDataMigration() {
	}

	static Path prepareDimension(StorageRegistry registry, Path root, String dimension) {
		prepare(registry, root, dimension);
		return root.resolve(dimension);
	}

	static void prepare(StorageRegistry registry, Path root, String... dimensions) {
		final var registered = registry.freeze();
		final Map<Path, JsonObject> manifests = new LinkedHashMap<>();
		// Preflight every installed namespace of every dimension before the first write.
		for (final String dimension : dimensions) {
			final Path file = root.resolve(dimension).resolve("manifest.json");
			try {
				final JsonObject manifest = read(file);
				final JsonObject entries = manifest.getAsJsonObject(NAMESPACES);
				for (final var namespace : registered) {
					if (!entries.has(namespace.name)) continue;
					final int previous = version(entries.getAsJsonObject(namespace.name), namespace.name, namespace.version);
					if (previous == 0 && namespace.name.equals(TSC_NAMESPACE_KEY)) {
						// Never interpret a missing manifest as permission to replay an old archive
						// over the current split tables.
						final Path directory = file.getParent();
						if (!Files.notExists(directory.resolve("mtr-migration/40002")) ||
								!Files.notExists(directory.resolve("simulation_state/mtr")) ||
								!Files.notExists(directory.resolve("rail_nodes")) ||
								!Files.notExists(directory.resolve("tracked_deferred/sidings")) ||
								!Files.notExists(directory.resolve("tracked_deferred/depots"))) {
							throw new IOException("Missing mtr version for existing split storage");
						}
					}
					if (previous < 0 || namespace.name.equals(TSC_NAMESPACE_KEY) &&
							previous != 0 && previous != LEGACY_VERSION && previous != namespace.version) {
						throw new IOException("Unsupported " + namespace.name + " schema " + previous);
					}
				}
				manifests.put(file, manifest);
			} catch (IOException | RuntimeException e) {
				throw new IllegalStateException("Cannot open " + file + ": " + e.getMessage(), e);
			}
		}

		manifests.forEach((file, manifest) -> {
			try {
				final Path directory = file.getParent();
				final JsonObject entries = manifest.getAsJsonObject(NAMESPACES);
				for (final var namespace : registered) {
					final String name = namespace.name;
					int previous = entries.has(name) ? version(entries.getAsJsonObject(name), name, namespace.version) : 0;
					if (previous == namespace.version) continue;
					if (name.equals(TSC_NAMESPACE_KEY) && previous == 0) {
						Migration40001.migrate(directory);
						publish(file, manifest, name, LEGACY_VERSION);
						previous = LEGACY_VERSION;
					}
					log.info("Upgrading {} to {} schema {}", directory, name, namespace.version);
					namespace.migration.migrate(directory, previous);
					publish(file, manifest, name, namespace.version);
				}
			} catch (IOException | RuntimeException e) {
				throw new IllegalStateException("Migration failed in " + file.getParent() + ": " + e.getMessage(), e);
			}
		});
	}

	private static void publish(Path file, JsonObject manifest, String name, int version) throws IOException {
		final JsonObject entries = manifest.getAsJsonObject(NAMESPACES);
		if (!entries.has(name)) entries.add(name, new JsonObject());
		entries.getAsJsonObject(name).addProperty(SCHEMA_VERSION, version);
		final String json = new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(manifest);
		FileLoader.replaceFile(file, out -> out.write(json.getBytes(StandardCharsets.UTF_8)));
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
