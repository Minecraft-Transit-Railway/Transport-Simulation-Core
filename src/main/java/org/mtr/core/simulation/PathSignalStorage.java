package org.mtr.core.simulation;

import org.msgpack.core.MessagePack;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.PathSignalConfiguration;
import org.mtr.core.data.Position;
import org.mtr.core.data.SignalLocation;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.tool.Angle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

/** One dimension's static signal configuration. No authorities, occupations or requests. */
final class PathSignalStorage {
	// MessagePack [version, [[x, y, z, travelDirectionName, allowFollowing], ...]]
	private static final int VERSION = 1;
	private final Path file;
	private Map<SignalLocation, Boolean> saved;

	PathSignalStorage(Path dimension, PathSignalConfiguration configuration) {
		file = dimension.resolve("path-signals.msgpack");
		try (final MessageUnpacker in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(Files.newInputStream(file))) {
			MessagePackReadChecks.expectArray(in, 2);
			final int version = in.unpackInt();
			if (version != VERSION) throw new IOException("Unsupported path signal version " + version);
			final int count = MessagePackReadChecks.readArraySize(in);
			final Map<SignalLocation, Boolean> loaded = new HashMap<>();
			for (int i = 0; i < count; i++) {
				MessagePackReadChecks.expectArray(in, 5);
				final Position node = new Position(in.unpackLong(), in.unpackLong(), in.unpackLong());
				final SignalLocation signal = new SignalLocation(node, Angle.valueOf(in.unpackString()));
				if (loaded.put(signal, in.unpackBoolean()) != null) throw new IOException("Duplicate signal " + signal);
			}
			MessagePackReadChecks.requireEnd(in);
			loaded.forEach(configuration::set);
		} catch (NoSuchFileException missing) {
			// Existing dimensions without a configuration start empty.
		} catch (IOException | RuntimeException e) {
			// Refuse to open the dimension so a later save cannot silently overwrite an unreadable file.
			throw new IllegalStateException("Cannot load " + file + ": " + e.getMessage(), e);
		}
		saved = configuration.signals();
	}

	void save(PathSignalConfiguration configuration) throws IOException {
		final Map<SignalLocation, Boolean> signals = configuration.signals();
		if (saved.equals(signals)) return;
		// Never write a file that would exceed MessagePackReadChecks.readArraySize on reload.
		if (signals.size() > (1 << 20)) throw new IOException("Too many path signals for " + file);
		final var ordered = new ArrayList<>(signals.keySet());
		ordered.sort(Comparator.comparing(SignalLocation::position).thenComparing(SignalLocation::travelDirection));
		FileLoader.replaceFile(file, stream -> {
			try (final var out = MessagePack.newDefaultPacker(stream)) {
				out.packArrayHeader(2).packInt(VERSION).packArrayHeader(ordered.size());
				for (final SignalLocation signal : ordered) {
					final Position node = signal.position();
					out.packArrayHeader(5).packLong(node.x()).packLong(node.y()).packLong(node.z())
							.packString(signal.travelDirection().name()).packBoolean(signals.get(signal));
				}
			}
		});
		saved = signals;
	}
}
