package org.mtr.core.data;

import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessagePacker;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.serializer.SerializedDataBaseWithId;
import org.mtr.core.tool.Angle;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/** Immutable position-specific settings. A missing direction means there is no signal. */
public record RailNode(Position position, Map<Angle, PathSignalConfiguration> signals) implements SerializedDataBaseWithId {

	public RailNode {
		position.toRailNodeKey(); // Refuse unrepresentable edits before changing a published map.
		signals = Map.copyOf(signals);
	}

	@Override
	public String getHexId() {
		return Utilities.numberToPaddedHexString(position.toRailNodeKey());
	}

	@Override
	public boolean isValid() {
		// Even a redundant default row must establish its file baseline before removal.
		return true;
	}

	boolean isDefault() {
		return signals.isEmpty();
	}

	RailNode withSignal(Angle direction, @Nullable PathSignalConfiguration configuration) {
		if (Objects.equals(signals.get(direction), configuration)) return this;
		final Map<Angle, PathSignalConfiguration> updated = new EnumMap<>(Angle.class);
		updated.putAll(signals);
		if (configuration == null) updated.remove(direction);
		else updated.put(direction, configuration);
		return new RailNode(position, updated);
	}

	/** The file name owns the position. The caller owns the unpacker and checks the file boundary. */
	public static RailNode decode(String hexId, MessageUnpacker in) throws IOException {
		try {
			final long key = Long.parseUnsignedLong(hexId, 16);
			if (!Utilities.numberToPaddedHexString(key).equals(hexId)) throw new IOException("Invalid rail node ID " + hexId);
			final Map<Angle, PathSignalConfiguration> signals = new EnumMap<>(Angle.class);
			final int fields = MessagePackReadChecks.readMapSize(in);
			if (fields > 1) throw new IOException("Unexpected or duplicate rail node field");
			if (fields == 1) {
				if (!"signals".equals(in.unpackString())) throw new IOException("Unknown rail node field");
				final int count = MessagePackReadChecks.readMapSize(in);
				for (int i = 0; i < count; i++) {
					final Angle direction = Angle.valueOf(in.unpackString());
					if (signals.put(direction, new PathSignalConfiguration(in.unpackBoolean())) != null) throw new IOException("Duplicate direction " + direction);
				}
			}
			return new RailNode(Position.fromRailNodeKey(key), signals);
		} catch (RuntimeException e) {
			throw new IOException("Invalid rail node " + hexId, e);
		}
	}

	public void encode(MessagePacker out) throws IOException {
		out.packMapHeader(1).packString("signals").packMapHeader(signals.size());
		// Keep the tracked bytes stable regardless of editing order.
		for (final Angle direction : Angle.values()) {
			final PathSignalConfiguration signal = signals.get(direction);
			if (signal != null) out.packString(direction.name()).packBoolean(signal.enableMovingBlock());
		}
	}
}
