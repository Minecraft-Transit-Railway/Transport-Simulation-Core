package org.mtr.core.simulation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.msgpack.core.MessagePack;
import org.mtr.core.data.Position;
import org.mtr.core.data.SignalLocation;
import org.mtr.core.tool.Angle;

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

	private Path file() {
		return root.resolve("line/path-signals.msgpack");
	}

	@Test
	void missingFileIsAnEmptyConfigurationAndDirectionsAreIndependent() throws IOException {
		open().stop();
		assertFalse(Files.exists(file()));
		final Simulator simulator = open();
		assertTrue(simulator.pathSignals.signals().isEmpty());
		simulator.pathSignals.set(REVERSE, false);
		simulator.pathSignals.set(FORWARD, true);
		simulator.stop();
		final byte[] first = Files.readAllBytes(file());

		final var loaded = Simulator.loadAll(root, DIMENSIONS, true);
		assertEquals(Map.of(FORWARD, true, REVERSE, false), loaded.getFirst().pathSignals.signals());
		assertTrue(loaded.getLast().pathSignals.signals().isEmpty());
		loaded.getLast().pathSignals.set(FORWARD, true);
		loaded.getLast().pathSignals.set(REVERSE, false);
		loaded.getLast().stop();
		assertArrayEquals(first, Files.readAllBytes(root.resolve("other/path-signals.msgpack")));

		loaded.getFirst().pathSignals.remove(FORWARD);
		loaded.getFirst().stop();
		final Simulator exclusiveOnly = open();
		assertEquals(Map.of(REVERSE, false), exclusiveOnly.pathSignals.signals());
		exclusiveOnly.pathSignals.clear();
		exclusiveOnly.stop();
		assertTrue(open().pathSignals.signals().isEmpty());
	}

	@Test
	void scheduledSaveCapturesConfigurationEdits() {
		final Simulator simulator = open();
		simulator.pathSignals.set(FORWARD, true);
		simulator.save();
		SimulatorTestSupport.step(simulator, 50);
		assertEquals(Map.of(FORWARD, true), open().pathSignals.signals());
		simulator.pathSignals.set(FORWARD, false);
		simulator.stop();
		assertEquals(Map.of(FORWARD, false), open().pathSignals.signals());
	}

	@Test
	void unreadableOrNewerConfigurationFailsClosed() throws IOException {
		open().stop();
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
				Files.write(file(), bytes);
				final var error = assertThrows(IllegalStateException.class, this::open);
				assertTrue(error.getMessage().contains(file().toString()));
				assertArrayEquals(bytes, Files.readAllBytes(file()));
			}
		}
	}

	@Test
	void failedWriteIsReportedAndCanBeRetried() throws IOException {
		final Simulator simulator = open();
		simulator.pathSignals.set(FORWARD, true);
		final Path obstacle = Files.createDirectory(file()).resolve("existing");
		Files.writeString(obstacle, "content");
		assertThrows(UncheckedIOException.class, simulator::stop);
		assertEquals("content", Files.readString(obstacle));
		Files.delete(obstacle);
		Files.delete(file());
		simulator.stop();
		assertEquals(Map.of(FORWARD, true), open().pathSignals.signals());
	}
}
