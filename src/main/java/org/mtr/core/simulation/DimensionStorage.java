package org.mtr.core.simulation;

import lombok.extern.log4j.Log4j2;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.Depot;
import org.mtr.core.data.Siding;
import org.mtr.core.data.TrainSimulationState;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.serializer.SerializedDataBaseWithId;
import org.mtr.core.simulation.StorageRegistry.Table;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** All file baselines and mutable callbacks belong to exactly one simulator. */
@Log4j2
final class DimensionStorage {
	private final Path directory;
	private final List<FileLoader<?>> configurations = new ArrayList<>();
	private final List<FileLoader<?>> trackedDeferred = new ArrayList<>();
	private final Map<String, Map<String, DeferredState.TableWriter>> alwaysDeferred = new LinkedHashMap<>();
	private final Set<Long> invalidSidings = new HashSet<>();
	private final Set<Long> invalidDepots = new HashSet<>();

	DimensionStorage(Path directory, Simulator simulator, StorageRegistry registry, boolean threaded) {
		this.directory = directory;
		try {
			for (final var namespace : registry.freeze()) {
				final var states = DeferredState.read(stateFile(namespace.name));
				for (final var table : registry.tables()) {
					if (table.id().namespace().equals(namespace.name)) {
						bind(simulator, table, states.remove(table.id().path()), threaded);
					}
				}
				if (!states.isEmpty()) throw new IOException("Unregistered state tables in " + namespace.name + ": " + states.keySet());
			}
		} catch (IOException | RuntimeException e) {
			throw new IllegalStateException("Cannot load " + directory + ": " + e.getMessage(), e);
		}
	}

	private Path stateFile(String namespace) {
		return directory.resolve("simulation_state").resolve(namespace);
	}

	private <T extends SerializedDataBaseWithId> void bind(Simulator sim, Table<T> table, @Nullable Map<String, byte[]> states, boolean threaded) throws IOException {
		final TableId id = table.id();
		final var rowStates = states == null ? Map.<String, byte[]>of() : states;
		if (table.alwaysDeferred() != null) {
			alwaysDeferred.computeIfAbsent(id.namespace(), ignored -> new LinkedHashMap<>()).put(id.path(),
					out -> DeferredState.writeRows(out, table.rows().apply(sim), table.alwaysDeferred()));
		} else if (states != null) {
			throw new IOException("Unexpected runtime data for " + id);
		}
		if (table.configuration() == null) {
			if (rowStates.size() > 1) throw new IOException("Multiple rows for singleton " + id);
			for (final var entry : rowStates.entrySet()) {
				try (var in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(entry.getValue())) {
					final T row = table.decoder().read(sim, entry.getKey(), in, null, null);
					MessagePackReadChecks.requireEnd(in);
					if (!row.getStorageKey().equals(entry.getKey())) throw new IOException("Invalid singleton key for " + id);
					table.add().accept(sim, row);
				}
			}
			return;
		}

		final var rows = table.rows().apply(sim);
		final Path path = directory.resolve(id.directoryName());
		final Path deferredPath = directory.resolve("tracked_deferred").resolve(id.directoryName());
		final var config = new FileLoader<>(rows, path, id.toString(), table.configuration());
		configurations.add(config);
		final var deferred = table.trackedDeferred() == null ? null : new FileLoader<>(rows, deferredPath, id.toString(), table.trackedDeferred());
		if (deferred != null) trackedDeferred.add(deferred);
		final Set<String> seen = new HashSet<>();
		FileLoader.readInOrder(path, threaded, file -> {
			final String key = file.getFileName().toString();
			final byte[] bytes = Files.readAllBytes(file);
			final byte[] state = rowStates.get(key);
			byte[] plan = null;
			try {
				if (deferred != null) plan = readOptional(deferredPath.resolve(FileLoader.fileName(key)));
				return decode(sim, table, key, bytes, plan, state);
			} catch (IOException | RuntimeException error) {
				if (table.trackedDeferred() == null && table.alwaysDeferred() == null) throw error;
				// Never drop the configuration just because its optional operating data failed.
				log.error("Cannot restore operating data for {}", file, error);
				if (plan != null && state != null) {
					try {
						return decode(sim, table, key, bytes, plan, null).invalidated();
					} catch (IOException | RuntimeException ignored) {
						// Check the configuration alone below.
					}
				}
				return decode(sim, table, key, bytes, null, null).invalidated();
			}
		}, (file, result) -> {
			final T row = result.row();
			if (!row.isValid()) {
				log.warn("Skipping invalid entity {}/{}", id, file);
				return;
			}
			if (!FileLoader.fileName(row.getStorageKey()).equals(file)) throw new IllegalStateException("Row key mismatch: " + file);
			if (!seen.add(row.getStorageKey())) throw new IllegalStateException("Duplicate row " + id + "/" + row.getStorageKey());
			if (result.invalid()) {
				if (row instanceof Siding siding) invalidSidings.add(siding.getId());
				if (row instanceof Depot depot) invalidDepots.add(depot.getId());
			}
			table.add().accept(sim, row);
			config.recordLoaded(file, result.config());
			if (deferred != null && result.plan() != null) deferred.recordLoaded(file, result.plan());
		}, true);
		// A config-only save may have removed the parent since the previous shutdown.
		if (deferred != null) deferred.trackOrphans();
	}

	private static byte @Nullable [] readOptional(Path path) throws IOException {
		try {
			return Files.readAllBytes(path);
		} catch (NoSuchFileException absent) {
			return null;
		}
	}

	private record Loaded<T>(T row, byte[] config, byte @Nullable [] plan, boolean invalid) {
		Loaded<T> invalidated() { return new Loaded<>(row, config, plan, true); }
	}

	private static <T extends SerializedDataBaseWithId> Loaded<T> decode(Simulator sim, Table<T> table, String key,
			byte[] config, byte @Nullable [] plan, byte @Nullable [] state) throws IOException {
		try (var c = input(config); var p = input(plan); var s = input(state)) {
			final T row = table.decoder().read(sim, key, c, p, s);
			// Unchanged 40001 whole-entity maps can have historical trailing bytes.
			if (!table.id().toString().equals("mtr:rails")) {
				MessagePackReadChecks.requireEnd(c);
			}
			if (p != null) MessagePackReadChecks.requireEnd(p);
			if (s != null) MessagePackReadChecks.requireEnd(s);
			return new Loaded<>(row, config, plan, false);
		}
	}

	private static @Nullable MessageUnpacker input(byte @Nullable [] bytes) {
		return bytes == null ? null : MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(bytes);
	}

	void discardInvalidFleets(Simulator simulator) {
		for (final Depot depot : simulator.depots) {
			if (invalidDepots.contains(depot.getId()) || depot.savedRails.stream().anyMatch(siding -> invalidSidings.contains(siding.getId()))) {
				log.warn("Discarding saved fleet for depot {} with unreadable operating data", depot.getHexId());
				for (final Siding siding : depot.savedRails) {
					if (invalidDepots.contains(depot.getId()) || invalidSidings.contains(siding.getId())) TrainSimulationState.reject(siding);
				}
			}
		}
		invalidDepots.clear();
		invalidSidings.clear();
	}

	void save(boolean automatic) {
		final long started = System.nanoTime();
		final List<IOException> failures = new ArrayList<>();
		int changed = saveFiles(configurations, failures);
		if (!automatic && failures.isEmpty()) {
			changed += saveFiles(trackedDeferred, failures);
			if (failures.isEmpty()) {
				for (final var entry : alwaysDeferred.entrySet()) {
					final Path file = stateFile(entry.getKey());
					try {
						DeferredState.write(file, entry.getValue());
						changed++;
					} catch (IOException | RuntimeException e) {
						failures.add(new IOException("Failed to save " + file, e));
					}
				}
			}
		}
		if (!failures.isEmpty()) {
			final IOException error = new IOException("Failed to save " + directory + " (" + failures.size() + " errors)");
			failures.forEach(error::addSuppressed);
			if (!automatic) throw new UncheckedIOException(error);
			log.error("Automatic save incomplete", error);
		} else if (changed > 0 || !automatic) {
			log.info("Save complete for {} ({} files changed in {} ms)", directory, changed, (System.nanoTime() - started) / 1_000_000);
		}
	}

	private static int saveFiles(List<FileLoader<?>> files, List<IOException> failures) {
		int changed = 0;
		for (final var table : files) {
			try {
				final var counts = table.save(true, failures::add);
				changed += counts.leftInt() + counts.rightInt();
			} catch (RuntimeException e) {
				failures.add(new IOException("Cannot save " + table.key, e));
			}
		}
		return changed;
	}
}
