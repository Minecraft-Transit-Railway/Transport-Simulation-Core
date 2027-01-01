package org.mtr.core.simulation;

import org.msgpack.core.MessagePack;
import org.msgpack.core.MessagePacker;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.serializer.SerializedDataBaseWithId;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** One file at {@code simulation_state/<namespace>}, [format, {table: {rowKey: bin}}]. */
public final class DeferredState {
	private static final int VERSION = 1;
	private static final int MAX_ROW_BYTES = 128 * 1024 * 1024;

	private DeferredState() {}

	@FunctionalInterface
	public interface TableWriter {
		void write(MessagePacker out) throws IOException;
	}

	static Map<String, Map<String, byte[]>> read(Path file) throws IOException {
		final Map<String, Map<String, byte[]>> tables = new HashMap<>();
		try (var in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(Files.newInputStream(file))) {
			MessagePackReadChecks.expectArray(in, 2);
			if (in.unpackInt() != VERSION) throw new IOException("Unsupported simulation state version");
			for (int n = MessagePackReadChecks.readMapSize(in); n > 0; n--) {
				final String name = in.unpackString();
				final Map<String, byte[]> rows = new HashMap<>();
				if (tables.put(name, rows) != null) throw new IOException("Duplicate table " + name);
				for (int i = MessagePackReadChecks.readMapSize(in); i > 0; i--) {
					final String key = in.unpackString();
					if (rows.put(key, readBinary(in)) != null) throw new IOException("Duplicate row " + name + "/" + key);
				}
			}
			MessagePackReadChecks.requireEnd(in);
		} catch (NoSuchFileException absent) {
			// No final save yet.
		} catch (IOException | RuntimeException e) {
			throw new IOException("Cannot read " + file, e);
		}
		return tables;
	}

	static byte[] readBinary(MessageUnpacker in) throws IOException {
		final int length = in.unpackBinaryHeader();
		if (length < 0 || length > MAX_ROW_BYTES) throw new IOException("Invalid deferred row size " + length);
		return in.readPayload(length);
	}

	// Each group pairs the generated fields with a simulator-specific extension.
	public static <T> void writeGroup(MessagePacker out, T row, FileLoader.Encoder<T> encode, byte[] extra) throws IOException {
		out.packArrayHeader(2);
		writeBinary(out, row, encode);
		out.packBinaryHeader(extra.length).writePayload(extra);
	}

	private static <T> void writeBinary(MessagePacker out, T value, FileLoader.Encoder<T> encoder) throws IOException {
		try (var buffer = MessagePack.newDefaultBufferPacker()) {
			encoder.encode(value, buffer);
			final byte[] bytes = buffer.toByteArray();
			if (bytes.length > MAX_ROW_BYTES) throw new IOException("Deferred row exceeds size limit");
			out.packBinaryHeader(bytes.length).writePayload(bytes);
		}
	}

	public static <T extends SerializedDataBaseWithId> void writeRows(MessagePacker out, Collection<T> rows, FileLoader.Encoder<T> encoder) throws IOException {
		final var valid = rows.stream().filter(SerializedDataBaseWithId::isValid).toList();
		if (valid.size() > 1 << 20) throw new IOException("Too many deferred entities");
		out.packMapHeader(valid.size());
		final var seen = new HashSet<String>();
		for (final T row : valid) {
			final String key = row.getStorageKey();
			if (!seen.add(key)) throw new IOException("Duplicate deferred row " + key);
			out.packString(key);
			writeBinary(out, row, encoder);
		}
	}

	public static void write(Path file, Map<String, TableWriter> writers) throws IOException {
		FileLoader.replaceFile(file, stream -> {
			try (var out = MessagePack.newDefaultPacker(stream)) {
				out.packArrayHeader(2).packInt(VERSION).packMapHeader(writers.size());
				for (final var entry : writers.entrySet()) {
					out.packString(entry.getKey());
					entry.getValue().write(out);
				}
			}
		});
	}
}
