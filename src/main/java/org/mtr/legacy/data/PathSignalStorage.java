package org.mtr.legacy.data;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.PathSignalConfiguration;
import org.mtr.core.data.Position;
import org.mtr.core.data.RailNode;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.tool.Angle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Read-only migration from the single-file directed signal configuration. */
final class PathSignalStorage {
	private PathSignalStorage() {
	}

	// MessagePack [version, [[x, y, z, travelDirectionName, allowFollowing], ...]]
	static Collection<RailNode> readLegacy(Path dimension) throws IOException {
		final Path file = dimension.resolve("path-signals.msgpack");
		try (final MessageUnpacker in = MessagePackReadChecks.UNPACKER_CONFIG.newUnpacker(Files.newInputStream(file))) {
			MessagePackReadChecks.expectArray(in, 2);
			final int version = in.unpackInt();
			if (version != 1) throw new IOException("Unsupported path signal version " + version);
			final int count = MessagePackReadChecks.readArraySize(in);
			final Map<Position, Map<Angle, PathSignalConfiguration>> loaded = new LinkedHashMap<>();
			for (int i = 0; i < count; i++) {
				MessagePackReadChecks.expectArray(in, 5);
				final Position node = new Position(in.unpackLong(), in.unpackLong(), in.unpackLong());
				final Angle direction = Angle.valueOf(in.unpackString());
				final var signals = loaded.computeIfAbsent(node, key -> new EnumMap<>(Angle.class));
				if (signals.put(direction, new PathSignalConfiguration(in.unpackBoolean())) != null) throw new IOException("Duplicate signal " + node + " " + direction);
			}
			MessagePackReadChecks.requireEnd(in);
			final var result = new ArrayList<RailNode>(loaded.size());
			loaded.forEach((node, signals) -> result.add(new RailNode(node, signals)));
			return result;
		} catch (NoSuchFileException missing) {
			return List.of();
		} catch (IOException | RuntimeException e) {
			throw new IOException("Cannot load " + file + ": " + e.getMessage(), e);
		}
	}
}
