package org.mtr.core.data;

import org.junit.jupiter.api.Test;
import org.msgpack.core.MessagePack;
import org.mtr.core.serializer.MessagePackReadChecks;
import org.mtr.core.tool.Angle;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class RailNodeTest {
	private static final int LIMIT = 1 << 25;

	@Test
	void positionKeysRoundTripAtEverySignedBoundary() throws IOException {
		final int[] horizontal = {-LIMIT, -1, 0, 1, LIMIT - 1};
		final var keys = new HashSet<String>();
		for (int x : horizontal) {
			for (int y : new int[]{-2048, -1, 0, 1, 2047}) {
				for (int z : horizontal) {
					final var node = new RailNode(new Position(x, y, z), Map.of(Angle.E, true, Angle.W, false));
					assertTrue(keys.add(node.getHexId()));
					try (final var out = MessagePack.newDefaultBufferPacker()) {
						node.encode(out);
						try (final var in = MessagePack.newDefaultUnpacker(out.toByteArray())) {
							assertEquals(node, RailNode.decode(node.getHexId(), in));
							MessagePackReadChecks.requireEnd(in);
						}
					}
				}
			}
		}
		assertEquals("0000000000000000", new RailNode(Position.ZERO, Map.of()).getHexId());
		assertEquals("FFFFFFFFFFFFFFFF", new RailNode(new Position(-1, -1, -1), Map.of()).getHexId());
		assertEquals("0000004004000001", new RailNode(new Position(1, 1, 1), Map.of()).getHexId());
	}

	@Test
	void railNamesUseTheSameKeysInCoordinateOrderForBothDirections() {
		final var a = new Position(-1, -1, -1);
		final var b = new Position(-1, 0, -200);
		final var c = new Position(-1, -1, 1);
		final String nodeA = new RailNode(a, Map.of()).getHexId();
		for (Position other : new Position[]{b, c, Position.ZERO, new Position(LIMIT - 1, 2047, LIMIT - 1)}) {
			final String nodeB = new RailNode(other, Map.of()).getHexId();
			assertEquals(nodeA + "-" + nodeB, Rail.storageKey(a, other));
			assertEquals(Rail.storageKey(a, other), Rail.storageKey(other, a));
			assertEquals(TwoPositionsBase.getHexId(a, other).substring(99), Rail.storageKey(a, other).substring(31));
		}
		assertThrows(IllegalArgumentException.class, () -> Rail.storageKey(a, new Position(0, 2048, 0)));
	}

	@Test
	void editsRejectAliasingCoordinatesWithoutChangingExistingSignals() {
		final var settings = new PathSignalConfiguration();
		settings.set(new SignalLocation(Position.ZERO, Angle.E), false);
		final var saved = settings.snapshot(true);
		for (Position invalid : new Position[]{
				new Position(-LIMIT - 1, 0, 0), new Position(LIMIT, 0, 0),
				new Position(0, -2049, 0), new Position(0, 2048, 0),
				new Position(0, 0, -LIMIT - 1), new Position(0, 0, LIMIT),
				new Position(0, 0, 2L * LIMIT)
		}) {
			assertThrows(IllegalArgumentException.class, () -> settings.set(new SignalLocation(invalid, Angle.E), true));
		}
		assertSame(saved, settings.snapshot(true));
		assertEquals(1, settings.nodes().size());
	}

	@Test
	void sparseEditsPreservePublishedViewsAndExclusiveSignals() {
		final var settings = new PathSignalConfiguration();
		final var rows = settings.nodes();
		final var east = new SignalLocation(Position.ZERO, Angle.E);
		final var west = new SignalLocation(Position.ZERO, Angle.W);
		final var empty = new RailNode(Position.ZERO, Map.of());
		assertTrue(empty.isValid());
		settings.addNode(empty);
		settings.remove(east);
		assertTrue(settings.signals().isEmpty());
		assertTrue(rows.isEmpty());

		settings.set(east, false);
		final var exclusive = settings.snapshot(true);
		settings.set(east, false);
		assertSame(exclusive, settings.snapshot(true));
		settings.set(west, true);
		assertEquals(Map.of(east, false), exclusive.followingBySignal());
		assertEquals(Map.of(east, false, west, true), settings.signals());
		assertTrue(settings.snapshot(false).followingBySignal().isEmpty());
		assertEquals(1, rows.size());
		final var node = rows.iterator().next();
		assertThrows(UnsupportedOperationException.class, () -> node.signals().clear());
		assertThrows(UnsupportedOperationException.class, rows::clear);
		assertThrows(IllegalArgumentException.class, () -> settings.addNode(node));
		settings.remove(west);
		assertEquals(Map.of(east, false), settings.signals());
		settings.remove(east);
		assertTrue(rows.isEmpty());
		settings.addNode(node);
		assertEquals(Map.of(east, false, west, true), settings.signals());
	}

	@Test
	void rejectsNoncanonicalNamesAndDamagedDirectionMaps() throws IOException {
		for (String name : new String[]{"0", "ffffffffffffffff", "00000000000000000", "000000000000000G"}) {
			try (final var in = MessagePack.newDefaultUnpacker(new byte[]{(byte) 0x80})) {
				assertThrows(IOException.class, () -> RailNode.decode(name, in));
			}
		}
		for (String last : new String[]{"E", "UNKNOWN"}) {
			try (final var out = MessagePack.newDefaultBufferPacker()) {
				out.packMapHeader(1).packString("signals").packMapHeader(2);
				out.packString("E").packBoolean(false).packString(last).packBoolean(true);
				try (final var in = MessagePack.newDefaultUnpacker(out.toByteArray())) {
					assertThrows(IOException.class, () -> RailNode.decode("0000000000000000", in));
				}
			}
		}
	}
}
