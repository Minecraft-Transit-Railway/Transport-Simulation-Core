package org.mtr.core.simulation;

import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.serializer.SerializedDataBaseWithId;
import org.mtr.core.simulation.FileLoader.Encoder;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** Assemble once per server before world preflight. Each simulator binds its own rows and baselines. */
public final class StorageRegistry {
	private final Map<String, Namespace> namespaces = new LinkedHashMap<>();
	private final Map<TableId, Table<?>> tables = new LinkedHashMap<>();
	private boolean frozen;

	public StorageRegistry() {
		CoreStorage.register(this);
	}

	@FunctionalInterface
	public interface Migration {
		/** Called for an unversioned namespace (version 0) or an older supported version. */
		void migrate(Path dimension, int previousVersion) throws IOException;
	}

	@FunctionalInterface
	public interface Decoder<T> {
		/** May run concurrently during load. Decode a detached row, leaving installation to the owner thread. */
		T read(Simulator simulator, String key, MessageUnpacker configuration, @Nullable MessageUnpacker trackedDeferred,
		       @Nullable MessageUnpacker alwaysDeferred) throws IOException;
	}

	record Table<T extends SerializedDataBaseWithId>(TableId id, Function<Simulator, ? extends Collection<T>> rows,
			BiConsumer<Simulator, T> add, Decoder<T> decoder, @Nullable Encoder<T> configuration,
			@Nullable Encoder<T> trackedDeferred, @Nullable Encoder<T> alwaysDeferred) {}

	public Namespace namespace(String name, int version, Migration migration) {
		requireOpen();
		TableId.validateName(name);
		if (version <= 0) throw new IllegalArgumentException("Invalid version for " + name);
		final var namespace = new Namespace(name, version, migration);
		if (namespaces.putIfAbsent(name, namespace) != null) throw new IllegalArgumentException("Duplicate namespace " + name);
		return namespace;
	}

	public final class Namespace {
		final String name;
		final int version;
		final Migration migration;

		private Namespace(String name, int version, Migration migration) {
			this.name = name;
			this.version = version;
			this.migration = migration;
		}

		public <T extends SerializedDataBaseWithId> void entities(String path, Function<Simulator, ? extends Collection<T>> rows,
				Decoder<T> decoder, Encoder<T> configuration, @Nullable Encoder<T> trackedDeferred, @Nullable Encoder<T> alwaysDeferred) {
			entities(path, rows, (sim, row) -> rows.apply(sim).add(row), decoder, configuration, trackedDeferred, alwaysDeferred);
		}

		public <T extends SerializedDataBaseWithId> void entities(String path, Function<Simulator, ? extends Collection<T>> rows,
				BiConsumer<Simulator, T> add, Decoder<T> decoder, Encoder<T> configuration,
				@Nullable Encoder<T> trackedDeferred, @Nullable Encoder<T> alwaysDeferred) {
			register(new Table<>(new TableId(name, path), rows, add, decoder, configuration, trackedDeferred, alwaysDeferred));
		}

		/** A run-time singleton has no configuration file to establish its existence. */
		public <T extends SerializedDataBaseWithId> void deferredSingleton(String path, Function<Simulator, T> capture,
				BiConsumer<Simulator, T> install, FileLoader.Decoder<T> decoder, Encoder<T> encoder) {
			register(new Table<>(new TableId(name, path), sim -> List.of(capture.apply(sim)), install,
					(sim, key, config, plan, state) -> decoder.decode(config), null, null, encoder));
		}
	}

	private void register(Table<?> table) {
		requireOpen();
		if (tables.putIfAbsent(table.id(), table) != null) throw new IllegalArgumentException("Duplicate table " + table.id());
	}

	private void requireOpen() {
		if (frozen) throw new IllegalStateException("Storage registration closed before world loading");
	}

	Collection<Namespace> freeze() {
		frozen = true;
		return List.copyOf(namespaces.values());
	}

	Collection<Table<?>> tables() {
		return List.copyOf(tables.values());
	}
}
