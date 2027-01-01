package org.mtr.core.simulation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.msgpack.core.MessagePack;
import org.msgpack.core.MessagePacker;
import org.msgpack.value.Value;
import org.mtr.core.data.*;
import org.mtr.core.tool.Angle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.msgpack.value.ValueFactory.*;
import static org.mtr.core.data.TransportMode.TRAIN;
import static org.mtr.core.tool.Utilities.MILLIS_PER_DAY;

/** Exercise the on-disk upgrade and both save triggers through the simulator's public entry points. */
final class StorageLifecycleTest {

	private static final long DEPOT_ID = 0xFEDCBA98765432ADL;
	private static final long SIDING_ID = 0x8ABCDEF1234567B9L;
	private static final String DEPOT = "depots/AD/FEDCBA98765432AD";
	private static final String SIDING = "sidings/B9/8ABCDEF1234567B9";
	private static final String SETTINGS = "settings/00/0000000000000000";
	private static final String DEFERRED = "tracked_deferred/";
	private static final String SNAPSHOT = "simulation_state/mtr";
	private static final long CLOCK = 1_714_237_812_345L;

	@TempDir
	Path root;

	private Path file(String relative) {
		return root.resolve("line").resolve(relative);
	}

	private Simulator open() {
		return new Simulator("line", new String[]{"line"}, root, false);
	}

	@Test
	void unversionedDecimalStationIsConvertedBeforeItsIdMovesToTheFileName() throws IOException {
		write("stations/42/42", out -> out.packMapHeader(4)
				.packString("id").packLong(42).packString("name").packString("北角")
				.packString("transportMode").packString("TRAIN").packString("zone").packInt(7));

		final Simulator simulator = open();
		assertEquals(7, simulator.stationIdMap.get(42L).getZone1());
		assertEquals(40002, namespaces().getAsJsonObject("mtr").get("schemaVersion").getAsInt());
		assertFalse(Files.exists(file("stations/42/42")));
		final var station = map("stations/2A/000000000000002A");
		assertFalse(station.containsKey(newString("id")));
		assertEquals(newString("北角"), station.get(newString("name")));

		simulator.stop();
		assertFalse(Files.exists(file(SETTINGS)));
		assertEquals(simulator.getCurrentMillis(), savedClock());
		assertEquals("北角", open().stationIdMap.get(42L).getName());
	}

	@Test
	void upgradePreservesUnsignedKeysRailPayloadsAndForeignNamespaces() throws IOException {
		final Rail rail = write40001();
		final byte[] original = Files.readAllBytes(file("rails/53/" + rail.getHexId()));
		final var foreign = namespaces().get("other_mod");
		final List<String> files = List.of("other_mod+depots/AD/FEDCBA98765432AD", DEFERRED + "other_mod+sidings/B9/8ABCDEF1234567B9", "simulation_state/other_mod");
		for (String name : files) {
			Files.createDirectories(file(name).getParent());
			Files.writeString(file(name), "opaque");
		}

		final Simulator simulator = Simulator.loadAll(root, new String[]{"line"}, true).getFirst();
		assertEquals(40002, namespaces().getAsJsonObject("mtr").get("schemaVersion").getAsInt());
		assertEquals("西湾车厂", simulator.depotIdMap.get(DEPOT_ID).getName());
		assertEquals("入库线", simulator.sidingIdMap.get(SIDING_ID).getName());
		assertEquals(1, simulator.sidingIdMap.get(SIDING_ID).getVehicleCars().size());
		assertTrue(simulator.railIdMap.containsKey(rail.getHexId()));
		assertEquals(101, rail.getHexId().length());
		assertEquals("0000000000000053-0000140000000053", rail.getStorageKey());
		assertFalse(Files.exists(file("rails/53/" + rail.getHexId())));
		assertArrayEquals(original, Files.readAllBytes(file("rails/53/" + rail.getStorageKey())));
		assertEquals(CLOCK % MILLIS_PER_DAY, simulator.getCurrentMillis() % MILLIS_PER_DAY);
		assertEquals(CLOCK % MILLIS_PER_DAY, savedClock() % MILLIS_PER_DAY);

		final var depot = map(DEPOT);
		final var siding = map(SIDING);
		assertEquals(newString("西湾车厂"), depot.get(newString("name")));
		assertFalse(depot.containsKey(newString("id")));
		assertEquals(1, siding.get(newString("vehicleCars")).asArrayValue().size());
		for (String excluded : List.of("id", "vehicles", "pathSidingToMainRoute", "pathMainRouteToSiding")) {
			assertFalse(siding.containsKey(newString(excluded)), excluded);
		}
		final var published = map(DEFERRED + DEPOT);
		for (String field : List.of("path", "lastGeneratedMillis", "generationResult", "generationErrors")) {
			assertFalse(depot.containsKey(newString(field)), field);
			assertTrue(published.containsKey(newString(field)), field);
		}
		assertEquals(1, published.get(newString("path")).asArrayValue().size());
		assertEquals(12345, published.get(newString("lastGeneratedMillis")).asIntegerValue().asLong());
		assertFalse(published.containsKey(newString("name")));
		assertTrue(Files.isRegularFile(file(DEFERRED + SIDING)));

		simulator.stop();
		final Depot reloaded = open().depotIdMap.get(DEPOT_ID);
		assertEquals(12345, reloaded.getLastGeneratedMillis());
		assertEquals(80, reloaded.getPath().getFirst().getEndDistance());
		assertEquals(foreign, namespaces().get("other_mod"));
		for (String name : files) assertEquals("opaque", Files.readString(file(name)), name);
	}

	@Test
	void upgradeCollapsesBothEncodingsOfOnlyTheSixteenBetaConnectorColors() throws IOException {
		final Rail rail = write40001();
		final String source = "rails/53/" + rail.getHexId();
		final var row = new LinkedHashMap<>(map(source));
		final var colors = new ArrayList<Value>();
		final var expected = new ArrayList<Value>();
		for (final int rgb : new int[]{
				0xFFFFFF, 0xD87F33, 0xB24CD8, 0x6699D8, 0xE5E533, 0x7FCC19, 0xF27FA5, 0x4C4C4C,
				0x999999, 0x4C7F99, 0x7F3FB2, 0x334CB2, 0x664C33, 0x667F33, 0x993333, 0x191919}) {
			colors.add(newInteger(0xFF000000 | rgb));
			colors.add(newInteger(0xFF000000L | rgb));
			colors.add(newInteger(rgb));
			expected.add(newInteger(rgb));
		}
		// Independent IDs include a non-palette red and a wider ID with beta red in its low bits.
		for (final long custom : new long[]{0x80000002L, 2, 0xFF123456L, 0x1FF993333L, 0xFFFF0000L}) {
			colors.add(newInteger(custom));
			expected.add(newInteger(custom));
		}
		row.put(newString("signalColors"), newArray(colors));
		row.put(newString("other_mod"), newString("preserved"));
		write(source, out -> out.packValue(newMap(row)).packInt(42)); // Trailing bytes from an in-place writer.

		final Simulator simulator = open();
		row.put(newString("signalColors"), newArray(expected));
		assertEquals(row, map("rails/53/" + rail.getStorageKey()));
		assertTrue(simulator.railIdMap.containsKey(rail.getHexId()));
		simulator.stop();
	}

	@Test
	void unversionedRailConvertsAdvancedRedAfterLegacyImport() throws IOException {
		final Rail rail = write40001WithAdvancedRed();
		Files.delete(file("manifest.json"));
		final Simulator simulator = open();
		assertTrue(simulator.railIdMap.get(rail.getHexId()).getSignalColors().contains(0x993333));
		simulator.stop();
	}

	@Test
	void interruptedRailRenameStillConvertsAdvancedRed() throws IOException {
		final Rail rail = write40001WithAdvancedRed();
		Files.move(file("rails/53/" + rail.getHexId()), file("rails/53/" + rail.getStorageKey()));
		final Simulator simulator = open();
		assertTrue(simulator.railIdMap.get(rail.getHexId()).getSignalColors().contains(0x993333));
		simulator.stop();
	}

	private Rail write40001WithAdvancedRed() throws IOException {
		final Rail rail = write40001();
		final String source = "rails/53/" + rail.getHexId();
		final var row = new LinkedHashMap<>(map(source));
		row.put(newString("signalColors"), newArray(newInteger(0xFF993333)));
		write(source, out -> out.packValue(newMap(row)));
		return rail;
	}

	@Test
	void interruptedRailRenamesDoNotOverwriteAnotherFileOrTruncateHighCoordinates() throws IOException {
		final Rail rail = write40001();
		final Path source = file("rails/53/" + rail.getHexId());
		final Path target = file("rails/53/" + rail.getStorageKey());
		Files.writeString(target, "occupied");
		assertThrows(IllegalStateException.class, this::open);
		assertEquals("occupied", Files.readString(target));
		assertTrue(Files.exists(source));
		assertEquals(40001, namespaces().getAsJsonObject("mtr").get("schemaVersion").getAsInt());
		Files.move(target, file("other-file"));
		Files.move(source, target); // A prior attempt already renamed this row.
		final String badKey = TwoPositionsBase.getHexId(Position.ZERO, new Position(1L << 25, 0, 83));
		final Path invalid = file("rails/53/" + badKey);
		Files.copy(target, invalid);
		assertThrows(IllegalStateException.class, this::open);
		assertTrue(Files.isRegularFile(invalid));
		Files.move(invalid, file("out-of-range"));
		final Simulator simulator = open();
		assertTrue(simulator.railIdMap.containsKey(rail.getHexId()));
		simulator.stop();
		assertEquals(List.of(target), FileLoader.listFiles(file("rails")));
	}

	@Test
	void scheduledSavesPublishOnlyConfigurationUntilStop() throws IOException {
		write40001();
		final Simulator simulator = open();
		final Depot depot = simulator.depotIdMap.get(DEPOT_ID);
		final Siding siding = simulator.sidingIdMap.get(SIDING_ID);
		final var paths = freeze(DEFERRED + DEPOT);
		final var legs = freeze(DEFERRED + SIDING);
		final var snapshot = freeze(SNAPSHOT);
		final var oldSettings = Files.exists(file(SETTINGS)) ? freeze(SETTINGS) : null;
		depot.getPath().clear();
		depot.setName("新车厂");
		siding.setName("新侧线");
		saveStep(simulator);
		assertEquals(newString("新车厂"), map(DEPOT).get(newString("name")));
		assertEquals(newString("新侧线"), map(SIDING).get(newString("name")));
		final var unchanged = freeze(SIDING);
		saveStep(simulator);
		saveStep(simulator);
		unchanged.assertUntouched();
		paths.assertUntouched();
		legs.assertUntouched();
		snapshot.assertUntouched();

		final Simulator beforeStop = open();
		assertEquals("新侧线", beforeStop.sidingIdMap.get(SIDING_ID).getName());
		assertEquals(1, beforeStop.depotIdMap.get(DEPOT_ID).getPath().size());
		assertEquals(CLOCK % MILLIS_PER_DAY, beforeStop.getCurrentMillis() % MILLIS_PER_DAY);
		simulator.stop();
		assertEquals(simulator.getCurrentMillis(), savedClock());
		assertEquals(0, map(DEFERRED + DEPOT).get(newString("path")).asArrayValue().size());
		if (oldSettings == null) assertFalse(Files.exists(file(SETTINGS)));
		else oldSettings.assertUntouched();
		final Simulator afterStop = open();
		assertTrue(afterStop.depotIdMap.get(DEPOT_ID).getPath().isEmpty());
		assertEquals(simulator.getCurrentMillis() % MILLIS_PER_DAY, afterStop.getCurrentMillis() % MILLIS_PER_DAY);
	}

	@Test
	void emptyFleetReplacesTheOldOneAndOrphanedGroupsCannotResurrectDeletedRows() throws IOException {
		write40001();
		final Simulator simulator = open();
		final Siding siding = simulator.sidingIdMap.get(SIDING_ID);
		SimulatorTestSupport.step(simulator, 50);
		assertEquals(1, vehicleCount(siding));
		simulator.stop();
		final Value key = newString(siding.getHexId());
		final Value full = rows("sidings").get(key);
		assertNotNull(full);
		final Simulator clearing = open();
		clearing.sidingIdMap.get(SIDING_ID).clearVehicles();
		clearing.stop();
		final Value empty = rows("sidings").get(key);
		assertNotNull(empty);
		assertNotEquals(full, empty);
		final Simulator deleting = open();
		assertEquals(0, vehicleCount(deleting.sidingIdMap.get(SIDING_ID)));

		final var snapshot = freeze(SNAPSHOT);
		final var legs = freeze(DEFERRED + SIDING);
		deleting.sidings.clear();
		deleting.sync();
		saveStep(deleting);
		assertFalse(Files.exists(file(SIDING)));
		snapshot.assertUntouched();
		legs.assertUntouched();
		assertTrue(open().sidings.isEmpty());
		deleting.stop();
		assertFalse(Files.exists(file(DEFERRED + SIDING)));
		assertFalse(rows("sidings").containsKey(key));
		assertTrue(open().sidings.isEmpty());
	}

	@Test
	void failedSplitResumesAt40001FromWholeMapsWithoutRunningTheImporterTwice() throws IOException {
		write("stations/42/42", out -> out.packMapHeader(4)
				.packString("id").packLong(42).packString("name").packString("Original")
				.packString("transport_mode").packString("TRAIN").packString("zone").packInt(9));
		write("depots/1/1", out -> out.packMapHeader(5).packString("id").packLong(1)
				.packString("name").packString("Depot").packString("last_generated_millis").packLong(678)
				.packString("departures").packArrayHeader(1).packInt(34).packString("route_ids").packArrayHeader(1).packInt(20));
		// Settings is the final table. Fail after config and plan rows have already been replaced.
		write(SETTINGS, out -> out.packInt(42));
		assertThrows(IllegalStateException.class, this::open);
		assertEquals(40001, namespaces().getAsJsonObject("mtr").get("schemaVersion").getAsInt());
		final String archive = "mtr-migration/40002/";
		final String station = "stations/2A/000000000000002A";
		final String depot = "depots/01/0000000000000001";
		assertFalse(map(station).containsKey(newString("id")));
		assertEquals(42, map(archive + station).get(newString("id")).asIntegerValue().asLong());
		assertEquals(678, map(archive + depot).get(newString("lastGeneratedMillis")).asIntegerValue().asLong());
		assertEquals(678, map(DEFERRED + depot).get(newString("lastGeneratedMillis")).asIntegerValue().asLong());
		assertFalse(Files.exists(file(SNAPSHOT)));
		final var original = freeze(archive + station);
		write(archive + SETTINGS, out -> out.packMapHeader(1).packString("lastSimulationMillis").packLong(CLOCK));
		final Simulator simulator = open();
		original.assertUntouched();
		assertEquals(40002, namespaces().getAsJsonObject("mtr").get("schemaVersion").getAsInt());
		assertEquals(9, simulator.stationIdMap.get(42L).getZone1());
		assertEquals(34, map(depot).get(newString("realTimeDepartures")).asArrayValue().get(0).asIntegerValue().asLong());
		assertEquals(CLOCK, savedClock());
	}

	@Test
	void aMissingManifestCannotReplayHistoricalDataOverAnUpgradedWorld() throws IOException {
		write40001();
		final var simulator = open();
		simulator.depotIdMap.get(DEPOT_ID).setName("Edited after upgrade");
		simulator.stop();
		final var config = freeze(DEPOT);
		Files.move(file("manifest.json"), file("missing.json"));
		assertThrows(IllegalStateException.class, this::open);
		config.assertUntouched();
		assertFalse(Files.exists(file("manifest.json")));
	}

	@Test
	void rebaseCustomGameDaysAlongWithWallTime() {
		final Simulator simulator = open();
		final long period = 123457;
		simulator.restoreClock(new Settings(CLOCK, 123, period, true, CLOCK - 123));
		simulator.stop();
		final Simulator restored = open();
		assertEquals(Math.floorMod(restored.getCurrentMillis() - 123, period), restored.getMillisOfGameMidnight());
		assertEquals(123, restored.getGameMillisAt(restored.getCurrentMillis()));
	}

	@Test
	void aFutureSecondDimensionPreventsAnyFirstDimensionUpgrade() throws IOException {
		write40001();
		final var manifest = freeze("manifest.json");
		final var row = freeze(DEPOT);
		Files.writeString(Files.createDirectories(root.resolve("other")).resolve("manifest.json"),
				"{\"schemaVersion\":1,\"namespaces\":{\"mtr\":{\"schemaVersion\":40003}}}");
		final var error = assertThrows(IllegalStateException.class, () -> Simulator.loadAll(root, new String[]{"line", "other"}, false));
		assertTrue(error.getMessage().contains("other"), error::getMessage);
		manifest.assertUntouched();
		row.assertUntouched();
		assertFalse(Files.exists(file(DEFERRED)));
		assertFalse(Files.exists(file(SNAPSHOT)));
	}

	private Rail write40001() throws IOException {
		Files.writeString(Files.createDirectories(file("")).resolve("manifest.json"), """
				{"schemaVersion":1,"namespaces":{"mtr":{"schemaVersion":40001},"other_mod":{"schemaVersion":99999,"data":[null,{"id":9}]}}}
				""");
		final Position from = new Position(0, 0, 83);
		final Position to = new Position(80, 0, 83);
		final Rail rail = Rail.newSidingRail(from, Angle.E, to, Angle.W, Rail.Shape.QUADRATIC,
				0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TRAIN);
		write("rails/53/" + rail.getHexId(), rail::encodeAllSaved);
		final Depot.Fields depot = new Depot.Fields();
		depot.id = DEPOT_ID;
		depot.name = "西湾车厂";
		depot.transportMode = TRAIN;
		depot.position1 = new Position(-1, -1, 82);
		depot.position2 = new Position(81, 1, 84);
		depot.lastGeneratedMillis = 12345;
		depot.path.add(new PathData(rail, SIDING_ID, 0, 0, 0, 80, from, Angle.E, to, Angle.W));
		write(DEPOT, out -> {
			depot.encodeAllSaved(out);
			out.packInt(17); // An old in-place writer could leave bytes after the first complete map.
		});
		final Siding.Fields siding = new Siding.Fields();
		siding.id = SIDING_ID;
		siding.name = "入库线";
		siding.transportMode = TRAIN;
		siding.position1 = from;
		siding.position2 = to;
		siding.railLength = 80;
		siding.acceleration = siding.deceleration = Siding.ACCELERATION_DEFAULT;
		siding.maxVehicles = 1;
		siding.vehicleCars.add(new VehicleCar("local", 10, 2, 0, -1, 1, 0, 0));
		write(SIDING, siding::encodeAllSaved);
		write(SETTINGS, new Settings(CLOCK)::encodeAllSaved);
		return rail;
	}

	private JsonObject namespaces() throws IOException {
		return JsonParser.parseString(Files.readString(file("manifest.json"))).getAsJsonObject().getAsJsonObject("namespaces");
	}

	private long savedClock() throws IOException {
		final byte[] group = rows("settings").get(newString("0000000000000000")).asBinaryValue().asByteArray();
		return single(group).asMapValue().map().get(newString("lastSimulationMillis")).asIntegerValue().asLong();
	}

	private Map<Value, Value> rows(String table) throws IOException {
		final var envelope = single(Files.readAllBytes(file(SNAPSHOT))).asArrayValue();
		assertEquals(2, envelope.size());
		assertEquals(1, envelope.get(0).asIntegerValue().asInt());
		final var rows = envelope.get(1).asMapValue().map().get(newString(table));
		return rows == null ? Map.of() : rows.asMapValue().map();
	}

	private Map<Value, Value> map(String name) throws IOException {
		return single(Files.readAllBytes(file(name))).asMapValue().map();
	}

	private static Value single(byte[] bytes) throws IOException {
		try (final var in = MessagePack.newDefaultUnpacker(bytes)) {
			final Value value = in.unpackValue();
			assertFalse(in.hasNext(), "A 40002 group must end after one value");
			return value;
		}
	}

	private void write(String name, Encoder encoder) throws IOException {
		Files.createDirectories(file(name).getParent());
		try (final var out = MessagePack.newDefaultPacker(Files.newOutputStream(file(name)))) {
			encoder.encode(out);
		}
	}

	@FunctionalInterface
	private interface Encoder {
		void encode(MessagePacker out) throws IOException;
	}

	private static int vehicleCount(Siding siding) {
		final var vehicles = new ObjectArrayList<Vehicle>();
		siding.iterateVehicles(vehicles::add);
		return vehicles.size();
	}

	private static void saveStep(Simulator simulator) {
		simulator.save();
		SimulatorTestSupport.step(simulator, 50);
	}

	// A rewrite of identical bytes is still a write. Use an old timestamp instead of sleeps.
	private Frozen freeze(String name) throws IOException {
		final Path path = file(name);
		Files.setLastModifiedTime(path, FileTime.fromMillis(946684800000L));
		return new Frozen(path, Files.readAllBytes(path), Files.getLastModifiedTime(path));
	}

	private record Frozen(Path path, byte[] bytes, FileTime modified) {
		void assertUntouched() throws IOException {
			assertEquals(modified, Files.getLastModifiedTime(path), path.toString());
			assertArrayEquals(bytes, Files.readAllBytes(path), path.toString());
		}
	}
}
