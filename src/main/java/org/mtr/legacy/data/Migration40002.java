package org.mtr.legacy.data;

import org.jspecify.annotations.Nullable;
import org.mtr.core.data.*;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.serializer.SerializedDataBaseWithId;
import org.mtr.core.simulation.DeferredState;
import org.mtr.core.simulation.FileLoader;
import org.mtr.core.simulation.FileLoader.Decoder;
import org.mtr.core.simulation.FileLoader.Encoder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

/** One-time split of historical embedded groups. Never runs during ordinary saving. */
public final class Migration40002 {
	private final Path directory;
	private final Map<String, DeferredState.TableWriter> runtime = new LinkedHashMap<>();

	private Migration40002(Path directory) {
		this.directory = directory;
	}

	public static void migrate(Path directory, int from) throws IOException {
		if (from != 40001) throw new IOException("No mtr migration from " + from);
		final var nodes = PathSignalStorage.readLegacy(directory);
		compactRailNames(directory.resolve("rails"));
		final var migration = new Migration40002(directory);
		// Only decode saved fields. Do not bind paths or run vehicles while converting a dimension.
		final var context = new ClientData();
		migration.split("stations", in -> Station.decodeAllSaved(in, context), Station::encodeTracked, null, null);
		migration.split("platforms", in -> Platform.decodeAllSaved(in, context), Platform::encodeTracked, null, null);
		migration.split("routes", in -> Route.decodeAllSaved(in, context), Route::encodeTracked, null, null);
		migration.split("landmarks", in -> new Landmark(Landmark.Fields.decodeAllSaved(in), context), Landmark::encodeTracked, null, null);
		migration.split("depots", in -> Depot.decodeAllSaved(in, context), Depot::encodeTracked, Depot::encodeTrackedDeferred, null);
		migration.split("sidings", in -> Siding.decodeAllSaved(in, context), Siding::encodeTracked,
				(row, out) -> DeferredState.writeGroup(out, row, Siding::encodeTrackedDeferred, new byte[0]),
				(row, out) -> DeferredState.writeGroup(out, row, Siding::encodeAlwaysDeferred, new byte[0]));
		migration.split("homes", in -> Home.decodeAllSaved(in, context), Home::encodeTracked, null, Home::encodeAlwaysDeferred);
		migration.split("lifts", in -> Lift.decodeAllSaved(in, context), Lift::encodeTracked, null, Lift::encodeAlwaysDeferred);
		migration.split("settings", Settings::decodeAllSaved, null, null, Settings::encodeAlwaysDeferred);
		if (!migration.runtime.isEmpty()) DeferredState.write(directory.resolve("simulation_state/mtr"), migration.runtime);
		for (final RailNode node : nodes) {
			FileLoader.replaceFile(directory.resolve("rail_nodes").resolve(FileLoader.fileName(node.getStorageKey())), node, RailNode::encode);
		}
	}

	// Old rail names already contain both endpoints. Neither the bucket nor the payload changes.
	// A retry skips completed renames. A collision must never replace another rail.
	private static void compactRailNames(Path rails) throws IOException {
		for (final Path file : FileLoader.listFiles(rails)) {
			final String[] parts = file.getFileName().toString().split("-", -1);
			if (parts.length == 2 && parts[0].length() == 16 && parts[1].length() == 16) continue;
			if (parts.length != 6) throw new IOException("Invalid 40001 rail key " + file);
			try {
				final Position first = endpoint(parts, 0);
				final Position second = endpoint(parts, 3);
				final String key = Rail.storageKey(first, second);
				final Path target = rails.resolve(FileLoader.fileName(key));
				if (!target.getParent().equals(file.getParent())) throw new IOException("Wrong rail bucket for " + file);
				Files.move(file, target);
			} catch (IllegalArgumentException e) {
				throw new IOException("Cannot pack rail endpoints for " + file, e);
			}
		}
	}

	private static Position endpoint(String[] parts, int offset) {
		return new Position(Long.parseUnsignedLong(parts[offset], 16), Long.parseUnsignedLong(parts[offset + 1], 16),
				Long.parseUnsignedLong(parts[offset + 2], 16));
	}

	private <T extends SerializedDataBaseWithId> void split(String table, Decoder<T> read, @Nullable Encoder<T> config,
			@Nullable Encoder<T> plan, @Nullable Encoder<T> state) throws IOException {
		final Path current = directory.resolve(table);
		final Path source = directory.resolve("mtr-migration/40002").resolve(table);
		// Keep original inputs outside the live tables until and after the manifest advances.
		// On a retry, always read from those inputs, never from a half-converted table.
		if (Files.notExists(source)) {
			if (Files.notExists(current)) return;
			Files.createDirectories(source.getParent());
			Files.move(current, source);
		}

		final var rows = new ArrayList<T>();
		final var keys = new HashSet<String>();
		for (final Path file : FileLoader.listFiles(source)) {
			try (var in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(Files.newInputStream(file))) {
				// The old in-place writer could leave trailing bytes after the first map.
				final T row = read.decode(in);
				final String key = FileLoader.fileName(row.getStorageKey());
				if (!keys.add(key)) throw new IOException("Duplicate key " + key);
				if (config != null) FileLoader.replaceFile(current.resolve(key), row, config);
				if (plan != null) FileLoader.replaceFile(directory.resolve("tracked_deferred").resolve(table).resolve(key), row, plan);
				if (state != null) rows.add(row);
			} catch (IOException | RuntimeException e) {
				throw new IOException("Cannot upgrade " + file, e);
			}
		}
		if (state != null && !rows.isEmpty()) runtime.put(table, out -> DeferredState.writeRows(out, rows, state));
	}
}
