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
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** One-time split of historical embedded groups. Never runs during ordinary saving. */
public final class Migration40002 {
	// The 4.1 beta connectors used these 16 MapColor values with all alpha bits set.
	private static final Set<Integer> ADVANCED_SIGNAL_COLORS = Set.of(
			0xFFFFFFFF, 0xFFD87F33, 0xFFB24CD8, 0xFF6699D8, 0xFFE5E533, 0xFF7FCC19, 0xFFF27FA5, 0xFF4C4C4C,
			0xFF999999, 0xFF4C7F99, 0xFF7F3FB2, 0xFF334CB2, 0xFF664C33, 0xFF667F33, 0xFF993333, 0xFF191919);

	private final Path directory;
	private final Map<String, DeferredState.TableWriter> runtime = new LinkedHashMap<>();

	private Migration40002(Path directory) {
		this.directory = directory;
	}

	public static void migrate(Path directory, int from) throws IOException {
		if (from != 40001) throw new IOException("No mtr migration from " + from);
		final var nodes = PathSignalStorage.readLegacy(directory);
		migrateRails(directory.resolve("rails"));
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

	private static void migrateRails(Path rails) throws IOException {
		for (final Path file : FileLoader.listFiles(rails)) {
			try {
				final String[] parts = file.getFileName().toString().split("-", -1);
				// An interrupted upgrade may already have renamed this row.
				if (parts.length == 2 && parts[0].length() == 16 && parts[1].length() == 16) {
					migrateSignalColors(file);
					continue;
				}
				if (parts.length != 6) throw new IOException("Invalid 40001 rail key " + file);
				final Position first = endpoint(parts, 0);
				final Position second = endpoint(parts, 3);
				final String key = Rail.storageKey(first, second);
				final Path target = rails.resolve(FileLoader.fileName(key));
				if (!target.getParent().equals(file.getParent())) throw new IOException("Wrong rail bucket for " + file);
				if (!Files.notExists(target)) throw new IOException("Duplicate rail " + target);
				migrateSignalColors(file);
				Files.move(file, target);
			} catch (IOException | RuntimeException e) {
				throw new IOException("Cannot upgrade " + file, e);
			}
		}
	}

	private static void migrateSignalColors(Path file) throws IOException {
		final byte[] bytes = Files.readAllBytes(file);
		try (var in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(bytes)) {
			for (int remaining = MessagePackReadChecks.readMapSize(in); remaining > 0; remaining--) {
				if (!in.unpackString().equals("signalColors")) {
					in.skipValue();
					continue;
				}
				final int start = Math.toIntExact(in.getTotalReadBytes());
				final var colors = new LinkedHashSet<Long>();
				boolean changed = false;
				for (int count = MessagePackReadChecks.readArraySize(in); count > 0; count--) {
					final long value = in.unpackLong();
					final int color = (int) value;
					// Both signed and unsigned 32-bit encodings exist. Preserve unrelated long IDs.
					if ((value == color || value == Integer.toUnsignedLong(color)) && ADVANCED_SIGNAL_COLORS.contains(color)) {
						colors.add(value & 0xFFFFFF);
						changed = true;
					} else {
						colors.add(value);
					}
				}
				if (!changed) return;
				// Copy the rest of the original map verbatim, including any unknown fields.
				// Older in-place writers could leave unrelated bytes after the first map.
				final int end = Math.toIntExact(in.getTotalReadBytes());
				in.skipValue((remaining - 1) * 2);
				final int mapEnd = Math.toIntExact(in.getTotalReadBytes());
				FileLoader.replaceFile(file, colors, (converted, out) -> {
					out.writePayload(bytes, 0, start);
					out.packArrayHeader(converted.size());
					for (final long color : converted) out.packLong(color);
					out.writePayload(bytes, end, mapEnd - end);
				});
				return;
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
