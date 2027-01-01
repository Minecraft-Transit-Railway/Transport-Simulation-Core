package org.mtr.core.simulation;

import it.unimi.dsi.fastutil.ints.IntIntImmutablePair;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import lombok.extern.log4j.Log4j2;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessagePack;
import org.msgpack.core.MessagePacker;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.serializer.SerializedDataBaseWithId;
import org.mtr.core.serializer.MessagePackReadChecks;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.CRC32C;
import java.util.zip.CheckedOutputStream;

/** File-per-row I/O. Registered tables bind a separate instance and baseline to each tracked group. */
@Log4j2
public final class FileLoader<T extends SerializedDataBaseWithId> {

	private static final Pattern ROW_KEY = Pattern.compile("[0-9A-F]+(?:-[0-9A-F]+)*");

	public final String key;
	private final Collection<T> dataSet;
	private final Path path;
	private final Encoder<T> allSaved;
	private final Encoder<T> tracked;
	private final @Nullable Encoder<T> trackedDeferred;
	private final Frequency frequency;
	private final Object2ObjectOpenHashMap<String, Baseline> baselines = new Object2ObjectOpenHashMap<>();

	FileLoader(Collection<T> rows, Path directory, String key, Encoder<T> encoder) {
		this.key = key;
		dataSet = rows;
		path = directory;
		allSaved = encoder;
		tracked = encoder;
		trackedDeferred = null;
		frequency = Frequency.ON_CHANGE;
	}

	void recordLoaded(String file, byte[] bytes) {
		final var checksum = new CRC32C();
		checksum.update(bytes);
		baselines.put(file, new Baseline(checksum.getValue(), 0));
	}

	/** Forget obsolete plans at the next full save, including parents deleted before a crash. */
	void trackOrphans() throws IOException {
		for (final Path file : listFiles(path)) {
			final String key = file.getFileName().toString();
			if (ROW_KEY.matcher(key).matches() && path.resolve(fileName(key)).equals(file)) {
				// A CRC32C can never equal -1. A row recreated before shutdown must be written.
				baselines.putIfAbsent(fileName(key), new Baseline(-1, 0));
			}
		}
	}

	// Legacy single-file API for callers with embedded groups.
	public FileLoader(ObjectSet<T> dataSet, Path rootPath, String key, boolean threaded, Decoder<T> decoder, Encoder<T> allSaved, Encoder<T> tracked) {
		this(dataSet, rootPath, key, threaded, decoder, allSaved, tracked, null, Frequency.ON_CHANGE);
	}

	public FileLoader(ObjectSet<T> dataSet, Path rootPath, String key, boolean threaded, Decoder<T> decoder, Encoder<T> allSaved, Encoder<T> tracked, @Nullable Encoder<T> trackedDeferred, Frequency frequency) {
		this.key = key;
		this.dataSet = dataSet;
		path = rootPath.resolve(key);
		this.allSaved = allSaved;
		this.tracked = tracked;
		this.trackedDeferred = trackedDeferred;
		this.frequency = frequency;
		readFiles(path, threaded, decoder, (file, value) -> {
			if (value.isValid()) {
				dataSet.add(value);
				try {
					baselines.put(file, new Baseline(hash(value, tracked), hash(value, trackedDeferred)));
				} catch (Exception e) {
					log.error("Could not establish baseline for {}", file, e);
				}
			} else {
				log.warn("Skipping invalid entity {}", file);
			}
		});
	}

	public IntIntImmutablePair save(boolean autoSave) {
		return save(autoSave, error -> log.error("Could not save {}", key, error));
	}

	IntIntImmutablePair save(boolean autoSave, Consumer<IOException> failures) {
		final ObjectOpenHashSet<String> deleted = new ObjectOpenHashSet<>(baselines.keySet());
		int filesWritten = 0;
		int filesDeleted = 0;
		for (final T value : dataSet) {
			if (!value.isValid()) {
				continue;
			}
			final String file;
			try {
				file = fileName(value.getStorageKey());
			} catch (IllegalArgumentException e) {
				failures.accept(new IOException("Invalid key in " + path + " for " + value.getHexId(), e));
				continue;
			}
			deleted.remove(file);
			try {
				final Baseline previous = baselines.get(file);
				final long current = hash(value, tracked);
				final boolean forced = frequency == Frequency.ALWAYS || !autoSave && frequency == Frequency.ALWAYS_DEFERRED;
				final boolean changed = previous == null || previous.tracked != current;
				if (!forced && !changed && autoSave) {
					continue;
				}
				final long deferred = hash(value, trackedDeferred);
				if (forced || changed || previous.deferred != deferred) {
					replaceFile(path.resolve(file), value, allSaved);
					baselines.put(file, new Baseline(current, deferred));
					filesWritten++;
				}
			} catch (Exception e) {
				failures.accept(new IOException("Failed to save " + path.resolve(file), e));
			}
		}

		for (final String file : deleted) {
			try {
				if (Files.deleteIfExists(path.resolve(file))) {
					filesDeleted++;
				}
				baselines.remove(file);
			} catch (IOException e) {
				failures.accept(new IOException("Failed to delete " + path.resolve(file), e));
			}
		}
		return new IntIntImmutablePair(filesWritten, filesDeleted);
	}

	public static String fileName(String id) {
		if (id.isEmpty() || id.indexOf('/') >= 0 || id.indexOf((char) 92) >= 0 || id.indexOf(':') >= 0 || id.indexOf('.') >= 0) {
			throw new IllegalArgumentException("Invalid row key " + id);
		}
		return id.substring(Math.max(0, id.length() - 2)) + "/" + id;
	}

	public static <T> void replaceFile(Path target, T value, Encoder<T> encoder) throws IOException {
		replaceFile(target, stream -> {
			try (final MessagePacker out = MessagePack.newDefaultPacker(stream)) {
				encoder.encode(value, out);
			}
		});
	}

	static void replaceFile(Path target, FileWriter writer) throws IOException {
		Files.createDirectories(target.getParent());
		final Path temp = Files.createTempFile(target.getParent(), ".saving-", ".tmp");
		try {
			try (final OutputStream out = Files.newOutputStream(temp)) {
				writer.write(out);
			}
			try {
				Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException ignored) {
				Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	private static <T> long hash(T value, @Nullable Encoder<T> encoder) throws IOException {
		if (encoder == null) {
			return 0;
		}
		final CRC32C checksum = new CRC32C();
		try (final MessagePacker out = MessagePack.newDefaultPacker(new CheckedOutputStream(OutputStream.nullOutputStream(), checksum))) {
			encoder.encode(value, out);
		}
		return checksum.getValue();
	}

	/** Snapshot the original bucket entries before any migration writes new files. */
	public static List<Path> listFiles(Path path) throws IOException {
		if (Files.notExists(path)) {
			return List.of();
		}
		try (final var stream = Files.walk(path, 2)) {
			return stream.filter(Files::isRegularFile).filter(file -> path.equals(file.getParent().getParent()))
					.filter(file -> !file.getFileName().toString().startsWith(".saving-")).toList();
		}
	}

	private static <T> void readFiles(Path path, boolean threaded, Decoder<T> decoder, BiConsumer<String, T> accept) {
		try {
			readInOrder(path, threaded, file -> readFile(file, decoder), accept, false);
		} catch (IOException e) {
			log.error("Failed to load {}", path, e);
		}
	}

	@FunctionalInterface
	interface RowReader<T> {
		T read(Path file) throws IOException;
	}

	/** Workers decode independently. Only the owner thread installs records, in discovery order. */
	static <T> void readInOrder(Path path, boolean threaded, RowReader<T> reader, BiConsumer<String, T> accept, boolean strict) throws IOException {
		try (final var executor = threaded ? Executors.newVirtualThreadPerTaskExecutor() : null) {
			final var files = listFiles(path);
			final var futures = new ArrayList<Future<T>>();
			if (executor != null) {
				for (final Path file : files) {
					futures.add(executor.submit(() -> reader.read(file)));
				}
			}
			for (int i = 0; i < files.size(); i++) {
				final Path file = files.get(i);
				try {
					final T value = executor == null ? reader.read(file) : futures.get(i).get();
					accept.accept(file.getParent().getFileName() + "/" + file.getFileName(), value);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					throw new IOException("Interrupted while loading " + file, e);
				} catch (Exception e) {
					if (strict) throw new IOException("Failed to read " + file + ": " + e.getMessage(), e);
					log.error("Failed to read {}", file, e);
				}
			}
		}
	}

	private static <T> T readFile(Path file, Decoder<T> decoder) throws IOException {
		// Older writers did not truncate existing files. Only the first map belongs to this entity.
		try (final MessageUnpacker in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(Files.readAllBytes(file))) {
			return decoder.decode(in);
		}
	}

	@FunctionalInterface
	interface FileWriter {
		void write(OutputStream out) throws IOException;
	}

	private record Baseline(long tracked, long deferred) {
	}

	public enum Frequency {
		ON_CHANGE, ALWAYS, ALWAYS_DEFERRED
	}

	@FunctionalInterface
	public interface Decoder<T> {
		T decode(MessageUnpacker in) throws IOException;
	}

	@FunctionalInterface
	public interface Encoder<T> {
		void encode(T value, MessagePacker out) throws IOException;
	}
}
