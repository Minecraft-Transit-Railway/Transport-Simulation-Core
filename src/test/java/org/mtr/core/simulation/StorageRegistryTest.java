package org.mtr.core.simulation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.serializer.SerializedDataBaseWithId;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class StorageRegistryTest {
	@TempDir Path root;
	private static final String KEY = "00000000000000AB";
	private static final String ROW = "extension+devices/AB/" + KEY;
	private final Map<Simulator, List<Device>> rows = new HashMap<>();
	private final AtomicInteger migrations = new AtomicInteger();
	private final AtomicInteger planWrites = new AtomicInteger();
	private final AtomicInteger stateWrites = new AtomicInteger();

	private record Device(int configuration, int plan, int state) implements SerializedDataBaseWithId {
		@Override public String getHexId() { return KEY; }
		@Override public boolean isValid() { return true; }
	}

	private List<Device> devices(Simulator simulator) {
		return rows.computeIfAbsent(simulator, ignored -> new ArrayList<>());
	}

	private StorageRegistry register() {
		final var registry = new StorageRegistry();
		final var extension = registry.namespace("extension", 3, (path, version) -> {
			assertEquals(0, version);
			migrations.incrementAndGet();
		});
		extension.entities("devices", this::devices,
				(sim, key, config, plan, state) -> new Device(config.unpackInt(), plan == null ? 0 : plan.unpackInt(), state == null ? 0 : state.unpackInt()),
				(device, out) -> out.packInt(device.configuration),
				(device, out) -> { planWrites.incrementAndGet(); out.packInt(device.plan); },
				(device, out) -> { stateWrites.incrementAndGet(); out.packInt(device.state); });
		return registry;
	}

	private static void autoSave(Simulator simulator) {
		simulator.save();
		SimulatorTestSupport.step(simulator, 50);
	}

	@Test void eachDimensionOwnsItsRowsAndAutosaveNeverEncodesDeferredGroups() throws IOException {
		final String[] names = {"first", "second"};
		final var registry = register();
		final var sims = Simulator.loadAll(root, names, false, registry);
		assertEquals(2, migrations.get());
		assertThrows(IllegalStateException.class, () -> registry.namespace("late", 1, (dir, v) -> {}));
		for (int i = 0; i < 2; i++) {
			final Simulator sim = sims.get(i);
			devices(sim).add(new Device(i + 1, i + 2, i + 3));
			autoSave(sim);
			final Path directory = root.resolve(names[i]);
			assertTrue(Files.exists(directory.resolve(ROW)));
			assertFalse(Files.exists(directory.resolve("tracked_deferred")));
			assertFalse(Files.exists(directory.resolve("simulation_state")));
		}
		assertEquals(0, planWrites.get());
		assertEquals(0, stateWrites.get());
		sims.forEach(Simulator::stop);
		final Path first = root.resolve("first");
		final Path state = first.resolve("simulation_state/extension");
		final Path plan = first.resolve("tracked_deferred").resolve(ROW);
		final byte[] savedState = Files.readAllBytes(state);
		final byte[] savedPlan = Files.readAllBytes(plan);
		devices(sims.getFirst()).set(0, new Device(8, 9, 10));
		autoSave(sims.getFirst());
		assertArrayEquals(savedState, Files.readAllBytes(state));
		assertArrayEquals(savedPlan, Files.readAllBytes(plan));
		final var resumed = Simulator.loadAll(root, names, true, register());
		assertEquals(2, migrations.get());
		assertEquals(List.of(new Device(8, 2, 3)), devices(resumed.getFirst()));
		assertEquals(List.of(new Device(2, 3, 4)), devices(resumed.getLast()));

		devices(resumed.getFirst()).clear();
		autoSave(resumed.getFirst());
		assertTrue(Files.isRegularFile(plan));
		final var afterCrash = Simulator.loadAll(root, names, true, register());
		assertTrue(devices(afterCrash.getFirst()).isEmpty());
		afterCrash.getFirst().stop();
		assertFalse(Files.exists(plan));
		assertTrue(DeferredState.read(state).get("devices").isEmpty());
	}

	@Test void failedReplacementKeepsPreviousBytesAndDoesNotAdvanceBaseline() throws IOException {
		final Simulator sim = new Simulator("line", new String[]{"line"}, root, false, register());
		final Path directory = root.resolve("line");
		final Path file = directory.resolve(ROW);
		devices(sim).add(new Device(1, 2, 3));
		sim.stop();
		final var previous = Files.readAllBytes(file);
		final var lastState = Files.readAllBytes(directory.resolve("simulation_state/extension"));
		final var saved = directory.resolve("previous");
		Files.move(file, saved);
		Files.createDirectory(file);
		Files.createFile(file.resolve("obstruction"));
		devices(sim).set(0, new Device(2, 3, 4));
		autoSave(sim);
		assertThrows(UncheckedIOException.class, sim::stop);
		assertArrayEquals(lastState, Files.readAllBytes(directory.resolve("simulation_state/extension")));
		Files.move(file, directory.resolve("obstruction"));
		Files.move(saved, file);
		assertArrayEquals(previous, Files.readAllBytes(file));
		autoSave(sim);
		assertArrayEquals(new byte[]{2}, Files.readAllBytes(file));
	}

	@Test void rejectAmbiguousNamesAndTooNewInstalledModulesBeforeMigration() throws IOException {
		final var registry = register();
		assertThrows(IllegalArgumentException.class, () -> registry.namespace("extension", 3, (dir, v) -> {}));
		for (String name : List.of("extension+other", "../stations", "COM1", "lpt2.log", "simulation_state", "tracked_deferred")) {
			assertThrows(IllegalArgumentException.class, () -> new TableId("mtr", name));
		}
		final Path second = Files.createDirectory(root.resolve("second"));
		Files.writeString(second.resolve("manifest.json"), """
				{"schemaVersion":1,"namespaces":{"mtr":{"schemaVersion":40002},"extension":{"schemaVersion":4}}}
				""");
		assertThrows(IllegalStateException.class, () -> Simulator.loadAll(root, new String[]{"first", "second"}, true, registry));
		assertEquals(0, migrations.get());
		assertFalse(Files.exists(root.resolve("first")));
	}
}
