package org.mtr.core.simulation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.msgpack.core.MessagePack;
import org.mtr.core.data.PathSignalConfiguration;
import org.mtr.core.data.Position;
import org.mtr.core.data.RailNode;
import org.mtr.core.data.SignalLocation;
import org.mtr.core.tool.Angle;
import org.mtr.legacy.data.Migration40002;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class PathSignalStorageTest {
	private static final Position NODE = new Position(-321, 55, 83);
	private static final SignalLocation FORWARD = new SignalLocation(NODE, Angle.SEE);
	private static final SignalLocation REVERSE = new SignalLocation(NODE, Angle.NWW);
	private static final String[] DIMENSIONS = {"line", "other"};

	@TempDir
	Path root;

	private Simulator open() {
		return new Simulator("line", DIMENSIONS, root, false);
	}

	private Path file(String dimension) {
		final String id = new RailNode(NODE, Map.of()).getHexId();
		return root.resolve(dimension).resolve("rail_nodes").resolve(FileLoader.fileName(id));
	}

	private Path legacyFile() throws IOException {
		final Path directory = Files.createDirectories(root.resolve("line"));
		Files.writeString(directory.resolve("manifest.json"), """
				{"schemaVersion":1,"namespaces":{"mtr":{"schemaVersion":40001}}}
				""");
		return directory.resolve("path-signals.msgpack");
	}

	@Test
	void missingFileIsAnEmptyConfigurationAndDirectionsAreIndependent() throws IOException {
		open().stop();
		assertFalse(Files.exists(file("line")));
		final Simulator simulator = open();
		assertTrue(simulator.railNodes.signals().isEmpty());
		simulator.railNodes.setSignal(REVERSE, PathSignalConfiguration.EXCLUSIVE);
		simulator.railNodes.setSignal(FORWARD, PathSignalConfiguration.MOVING_BLOCK);
		simulator.stop();
		final byte[] first = Files.readAllBytes(file("line"));

		final var loaded = Simulator.loadAll(root, DIMENSIONS, true);
		assertEquals(Map.of(FORWARD, PathSignalConfiguration.MOVING_BLOCK, REVERSE, PathSignalConfiguration.EXCLUSIVE), loaded.getFirst().railNodes.signals());
		assertTrue(loaded.getLast().railNodes.signals().isEmpty());
		loaded.getLast().railNodes.setSignal(FORWARD, PathSignalConfiguration.MOVING_BLOCK);
		loaded.getLast().railNodes.setSignal(REVERSE, PathSignalConfiguration.EXCLUSIVE);
		loaded.getLast().stop();
		assertArrayEquals(first, Files.readAllBytes(file("other")));

		loaded.getFirst().railNodes.removeSignal(FORWARD);
		loaded.getFirst().stop();
		final Simulator exclusiveOnly = open();
		assertEquals(Map.of(REVERSE, PathSignalConfiguration.EXCLUSIVE), exclusiveOnly.railNodes.signals());
		exclusiveOnly.railNodes.clearSignals();
		exclusiveOnly.stop();
		assertFalse(Files.exists(file("line")));
		assertTrue(Files.exists(file("other")));
		assertTrue(open().railNodes.signals().isEmpty());
	}

	@Test
	void scheduledSaveCapturesConfigurationEdits() {
		final Simulator simulator = open();
		simulator.railNodes.setSignal(FORWARD, PathSignalConfiguration.MOVING_BLOCK);
		simulator.save();
		SimulatorTestSupport.step(simulator, 50);
		assertEquals(Map.of(FORWARD, PathSignalConfiguration.MOVING_BLOCK), open().railNodes.signals());
		simulator.railNodes.setSignal(FORWARD, PathSignalConfiguration.EXCLUSIVE);
		simulator.stop();
		assertEquals(Map.of(FORWARD, PathSignalConfiguration.EXCLUSIVE), open().railNodes.signals());
	}

	@Test
	void migratesDirectionsTogetherAndNeverReadsTheLegacyFileAgain() throws IOException {
		final Path legacy = legacyFile();
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			out.packArrayHeader(2).packInt(1).packArrayHeader(2);
			for (final SignalLocation signal : new SignalLocation[]{FORWARD, REVERSE}) {
				out.packArrayHeader(5).packLong(NODE.x()).packLong(NODE.y()).packLong(NODE.z())
						.packString(signal.travelDirection().name()).packBoolean(signal.equals(FORWARD));
			}
			Files.write(legacy, out.toByteArray());
		}
		final Simulator migrated = open();
		final var expected = Map.of(FORWARD, PathSignalConfiguration.MOVING_BLOCK, REVERSE, PathSignalConfiguration.EXCLUSIVE);
		assertEquals(expected, migrated.railNodes.signals());
		assertEquals(1, migrated.railNodes.nodes().size());
		assertTrue(Files.isRegularFile(file("line")));
		migrated.stop();
		Files.write(legacy, new byte[]{0});
		assertEquals(expected, open().railNodes.signals());
	}

	@Test
	void emptyNodeRowIsRemovedByTheNextSave() throws IOException {
		open().stop();
		final Path file = file("line");
		Files.createDirectories(file.getParent());
		Files.write(file, new byte[]{(byte) 0x80}); // empty MessagePack map
		final Simulator loaded = open();
		assertTrue(loaded.railNodes.nodes().isEmpty());
		loaded.stop();
		assertFalse(Files.exists(file));
	}

	@Test
	void unreadableNodeFailsClosed() throws IOException {
		open().stop();
		final Path file = file("line");
		Files.createDirectories(file.getParent());
		final byte[] corrupt = {(byte) 0x81};
		Files.write(file, corrupt);
		assertThrows(IllegalStateException.class, this::open);
		assertArrayEquals(corrupt, Files.readAllBytes(file));
	}

	@Test
	void unreadableOrNewerLegacyConfigurationFailsClosed() throws IOException {
		final Path file = legacyFile();
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			out.packArrayHeader(2).packInt(1).packArrayHeader(2);
			for (int i = 0; i < 2; i++) {
				out.packArrayHeader(5).packLong(0).packLong(0).packLong(0).packString("E").packBoolean(i == 0);
			}
			for (byte[] bytes : new byte[][]{
					out.toByteArray(), // same directed signal twice
					{(byte) 0x92, 2, (byte) 0x90}, // unsupported version
					{(byte) 0x92, 1, (byte) 0x90, 0}, // trailing data
					{(byte) 0x92, 1, (byte) 0x91}, // truncated signal
					{}
			}) {
				Files.write(file, bytes);
				final var error = assertThrows(IOException.class, () -> Migration40002.migrate(file.getParent(), 40001));
				assertTrue(error.getMessage().contains(file.toString()));
				assertThrows(IllegalStateException.class, this::open);
				assertArrayEquals(bytes, Files.readAllBytes(file));
			}
		}
	}

	@Test
	void migrationRejectsOutOfRangePositionsBeforePublishingAnyRows() throws IOException {
		final Path legacy = legacyFile();
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			out.packArrayHeader(2).packInt(1).packArrayHeader(2);
			for (long y : new long[]{NODE.y(), 2048}) {
				out.packArrayHeader(5).packLong(NODE.x()).packLong(y).packLong(NODE.z()).packString("E").packBoolean(false);
			}
			Files.write(legacy, out.toByteArray());
			assertThrows(IllegalStateException.class, this::open);
			assertFalse(Files.exists(file("line")));
			assertArrayEquals(out.toByteArray(), Files.readAllBytes(legacy));
		}
	}

	@Test
	void failedWriteIsReportedAndCanBeRetried() throws IOException {
		final Simulator simulator = open();
		simulator.railNodes.setSignal(FORWARD, PathSignalConfiguration.MOVING_BLOCK);
		final Path obstacle = Files.createDirectories(file("line")).resolve("existing");
		Files.writeString(obstacle, "content");
		assertThrows(UncheckedIOException.class, simulator::stop);
		assertEquals("content", Files.readString(obstacle));
		Files.delete(obstacle);
		Files.delete(file("line"));
		simulator.stop();
		assertEquals(Map.of(FORWARD, PathSignalConfiguration.MOVING_BLOCK), open().railNodes.signals());
	}
}
