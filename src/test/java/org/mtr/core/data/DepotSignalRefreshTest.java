package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.msgpack.core.MessagePack;
import org.mtr.core.operation.DeleteDataRequest;
import org.mtr.core.operation.DepotOperationByIds;
import org.mtr.core.servlet.OperationProcessor;
import org.mtr.core.servlet.QueueObject;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.*;
import static org.mtr.core.data.SidingSignalingPlan.Status.*;
import static org.mtr.core.data.TrainSimulationTestSupport.*;
import static org.mtr.core.data.TransportMode.TRAIN;

final class DepotSignalRefreshTest {
	private static final SignalLocation ENTRANCE = new SignalLocation(node(220, 0), Angle.E);
	private static final SignalLocation EXIT = new SignalLocation(node(300, 0), Angle.E);

	private Simulator simulator;
	private Path directory;
	private Depot depot;
	private Siding first;
	private Siding second;

	@BeforeEach
	void setUp(@TempDir Path directory) {
		this.directory = directory;
		simulator = new Simulator("line", new String[]{"line"}, directory, false);
		for (int z : new int[]{0, 24}) {
			place(simulator, Rail.newSidingRail(node(0, z), Angle.E, node(80, z), Angle.W, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TRAIN));
			connect(simulator, node(80, z), node(180, 0));
		}
		place(simulator, savedRail(180, 220, false));
		placeOrdinaryRail(simulator, 220, 300);
		placeOrdinaryRail(simulator, 300, 380);
		place(simulator, savedRail(380, 420, false));

		final Route route = new Route(TRAIN, simulator);
		for (int x : new int[]{220, 420}) {
			final Platform platform = simulator.platforms.stream().filter(p -> p.containsPos(node(x, 0))).findFirst().orElseThrow();
			platform.setDwellTime(10000);
			final RoutePlatformData stop = new RoutePlatformData(platform.getId());
			stop.platform = platform;
			route.getRoutePlatforms().add(stop);
		}
		simulator.routeIdMap.put(route.getId(), route);
		depot = new Depot(TRAIN, simulator);
		depot.setUseRealTime(true);
		depot.setUsePathBasedSignaling(true);
		depot.getRouteIds().add(route.getId());
		depot.writeRouteCache(simulator.routeIdMap);
		for (Siding siding : simulator.sidings) {
			siding.setVehicleCars(fourCarMTrainMini());
			siding.setMaxVehicles(1);
			siding.setAcceleration(Siding.ACCELERATION_DEFAULT);
			siding.setDeceleration(Siding.ACCELERATION_DEFAULT);
			((SidingCommon) siding).bindArea(depot);
			depot.savedRails.add(siding);
		}
		depot.init();
		assertEquals(2, depot.savedRails.size());
		final var sidings = depot.savedRails.iterator();
		first = sidings.next();
		second = sidings.next();
		simulator.pathSignals.set(ENTRANCE, true);
		simulator.pathSignals.set(EXIT, false);
	}

	private void requestRefresh() {
		Depot.generateDepots(simulator, ObjectArrayList.of(depot));
	}

	// Advance the real path finders independently so the test does not depend on their wall-clock budget.
	private void finishMainRoute() {
		for (int i = 0; i < 20; i++) depot.tick();
		assertFalse(depot.getPath().isEmpty());
		assertNull(first.getSignalingPlan());
		assertNull(second.getSignalingPlan());
	}

	private static SidingSignalingPlan finish(Siding siding) {
		for (int i = 0; i < 100 && siding.getSignalingPlan() == null; i++) assertFalse(siding.tick());
		assertNotNull(siding.getSignalingPlan());
		return siding.getSignalingPlan();
	}

	private static void assertSharedSection(SidingSignalingPlan plan, boolean expected) {
		assertEquals(PATH_BASED, plan.status());
		final var section = plan.routes().blocks().stream().filter(block -> block.endpoints().entrance().equals(ENTRANCE)).findFirst().orElseThrow();
		assertEquals(EXIT, section.endpoints().exit());
		assertEquals(expected, section.allowsFollowing());
	}

	private void registerAreasAndRoute() {
		// Preserve the real area and route ownership that sync reconstructs on load.
		depot.setName("Depot");
		depot.setCorners(new Position(-10, -5, -10), new Position(90, 5, 40));
		simulator.depots.add(depot);
		final Route route = depot.routes.getFirst();
		route.setName("Line");
		simulator.routes.add(route);
		for (int x : new int[]{200, 400}) {
			final Station station = new Station(simulator);
			station.setName("Station " + x);
			station.setCorners(new Position(x - 30, -5, -6), new Position(x + 30, 5, 6));
			simulator.stations.add(station);
		}
		simulator.sync();
	}

	@Test
	void reloadCompilesSavedSignalsBeforeTheFirstRefresh() {
		registerAreasAndRoute();
		requestRefresh();
		finishMainRoute();
		assertSharedSection(finish(first), true);
		assertSharedSection(finish(second), true);
		simulator.stop();

		final Simulator copy = new Simulator("line", new String[]{"line"}, directory, false);
		assertEquals(2, copy.sidings.size());
		assertEquals(simulator.pathSignals.signals(), copy.pathSignals.signals());
		assertEquals(Boolean.FALSE, copy.pathSignals.signals().get(EXIT));
		for (final Siding siding : copy.sidings) {
			assertSharedSection(siding.getSignalingPlan(), true);
		}
	}

	private Vehicle onlyTrain(Siding siding) {
		final var vehicles = new ObjectArrayList<Vehicle>();
		siding.iterateVehicles(vehicles::add);
		assertEquals(1, vehicles.size());
		return vehicles.getFirst();
	}

	private void removeOccupiedSiding(boolean removeRail) {
		registerAreasAndRoute();
		requestRefresh();
		finishMainRoute();
		finish(first);
		finish(second);
		((Data) simulator).setCurrentMillis(0);
		assertTrue(first.addDeparture(1050));
		assertTrue(second.addDeparture(11100));
		for (int i = 0; i < 115; i++) tickSimulator(simulator, 100);

		final Vehicle leader = onlyTrain(first);
		final Vehicle waiting = onlyTrain(second);
		final Rail platform = Data.tryGet(simulator.positionsToRail, node(180, 0), node(220, 0));
		final var authority = simulator.trainSignaling.authorityFor(leader);
		assertNotNull(authority);
		assertTrue(platform.isPathProtected());
		assertFalse(waiting.getIsOnRoute());

		final var removal = new DeleteDataRequest();
		if (removeRail) removal.addRailId(first.rail.getHexId());
		else removal.addSidingId(first.getId());
		removal.delete(simulator);

		assertFalse(simulator.sidings.contains(first));
		assertNull(simulator.trainSignaling.authorityFor(leader));
		assertEquals(0, authority.activeUseCount());
		assertFalse(platform.isPathProtected());
		assertNull(first.getVehicleById(leader.getId()));
		// The last occupancy snapshot still protects this step. The pending train can retry.
		tickSimulator(simulator, 100);
		assertFalse(waiting.getIsOnRoute());
		tickSimulator(simulator, 100);
		assertTrue(waiting.getIsOnRoute());
		assertNotNull(simulator.trainSignaling.authorityFor(waiting));
		assertTrue(platform.isPathProtected());
	}

	@Test
	void deletingSidingReleasesItsTrainAndLetsWaitingDepartureRetry() {
		removeOccupiedSiding(false);
	}

	@Test
	void deletingSidingRailReleasesItsTrainAndLetsWaitingDepartureRetry() {
		removeOccupiedSiding(true);
	}

	@Test
	void deletingLastPendingSidingPublishesTimetableForTheSurvivor() {
		registerAreasAndRoute();
		depot.getRealTimeDepartures().add(1050L);
		((Data) simulator).setCurrentMillis(0);
		requestRefresh();
		finishMainRoute();
		finish(second);
		new DeleteDataRequest().addSidingId(first.getId()).delete(simulator);
		assertEquals(DepotCommon.GeneratedStatus.SUCCESSFUL, depot.getLastGeneratedStatus());
		for (int i = 0; i < 15; i++) tickSimulator(simulator, 100);
		assertNotNull(simulator.trainSignaling.authorityFor(onlyTrain(second)));
	}

	@Test
	void deletingAllSidingsDuringMainSearchReportsNoSidings() {
		registerAreasAndRoute();
		requestRefresh();
		new DeleteDataRequest().addSidingId(first.getId()).addSidingId(second.getId()).delete(simulator);
		for (int i = 0; i < 20; i++) depot.tick();
		assertEquals(DepotCommon.GeneratedStatus.NO_SIDINGS, depot.getLastGeneratedStatus());
	}

	@Test
	void deletingAllSidingsDuringGenerationReportsNoSidings() {
		registerAreasAndRoute();
		requestRefresh();
		finishMainRoute();
		new DeleteDataRequest().addSidingId(first.getId()).addSidingId(second.getId()).delete(simulator);
		assertEquals(DepotCommon.GeneratedStatus.NO_SIDINGS, depot.getLastGeneratedStatus());
	}

	@Test
	void removingSignalsBetweenSidingCompletionsTakesEffectOnNextRefresh() {
		requestRefresh();
		finishMainRoute();
		final var original = finish(first);
		assertSharedSection(original, true);
		simulator.pathSignals.clear();
		assertSharedSection(finish(second), true);
		assertSame(original, first.getSignalingPlan());

		requestRefresh();
		finishMainRoute();
		assertEquals(NO_MAIN_ROUTE_SIGNAL, finish(second).status());
		assertEquals(NO_MAIN_ROUTE_SIGNAL, finish(first).status());
		assertEquals(DepotCommon.GeneratedStatus.PATH_NOT_FOUND, depot.getLastGeneratedStatus());
		assertFalse(first.addDeparture(1050));
	}

	@Test
	void changingFollowingBeforeMainRouteCompletesDoesNotAffectThisRequest() {
		requestRefresh();
		simulator.pathSignals.set(ENTRANCE, false);
		finishMainRoute();
		assertSharedSection(finish(first), true);
		assertSharedSection(finish(second), true);

		requestRefresh();
		finishMainRoute();
		assertSharedSection(finish(first), false);
		assertSharedSection(finish(second), false);
	}

	@Test
	void supersededSearchCannotPublishIntoNewMainRoute() {
		requestRefresh();
		finishMainRoute();
		final var original = finish(first);
		simulator.pathSignals.set(ENTRANCE, false);
		requestRefresh();
		final var pendingStatus = depot.getLastGeneratedStatus();
		for (int i = 0; i < 20; i++) assertFalse(second.tick());
		assertEquals(pendingStatus, depot.getLastGeneratedStatus());
		assertNull(second.getSignalingPlan());
		assertSame(original, first.getSignalingPlan());
		finishMainRoute();
		assertSharedSection(finish(second), false);
		assertSharedSection(finish(first), false);
	}

	private Vehicle parkedTrain() {
		first.simulateVehicles(50, null);
		return onlyTrain(first);
	}

	@Test
	void finishedSidingCannotUseOldTimetableWhileAnotherSidingIsPending() throws Exception {
		requestRefresh();
		finishMainRoute();
		finish(first);
		finish(second);
		first.startGeneratingDepartures();
		assertTrue(first.addDeparture(1050));

		((Data) simulator).setCurrentMillis(1000);
		requestRefresh();
		finishMainRoute();
		assertSharedSection(finish(first), true);
		final var train = parkedTrain();
		((Data) simulator).setCurrentMillis(1050);
		first.simulateVehicles(50, trainPositionFrames(simulator));
		assertFalse(train.getIsOnRoute());
		assertNull(simulator.trainSignaling.authorityFor(train));

		// A clock update can recalculate the timetable between the two completions.
		depot.getRealTimeDepartures().add(1100);
		depot.getRealTimeDepartures().add(1100);
		depot.generatePlatformDirectionsAndWriteDeparturesToSidings();
		((Data) simulator).setCurrentMillis(1100);
		first.simulateVehicles(50, trainPositionFrames(simulator));
		assertFalse(train.getIsOnRoute());
		depot.getRealTimeDepartures().clear();
		depot.getRealTimeDepartures().add(1150);
		depot.getRealTimeDepartures().add(1200);
		finish(second);
		assertEquals(DepotCommon.GeneratedStatus.SUCCESSFUL, depot.getLastGeneratedStatus());
		((Data) simulator).setCurrentMillis(1200);
		first.simulateVehicles(100, trainPositionFrames(simulator));
		assertTrue(train.getIsOnRoute());
		assertNotNull(simulator.trainSignaling.authorityFor(train));
	}

	@Test
	void failedMainSearchLeavesThePublishedTrainAndAuthorityUntilSidingRegeneration() throws Exception {
		requestRefresh();
		finishMainRoute();
		final var original = finish(first);
		finish(second);
		first.startGeneratingDepartures();
		assertTrue(first.addDeparture(1050));
		((Data) simulator).setCurrentMillis(1000);
		final var train = parkedTrain();
		((Data) simulator).setCurrentMillis(1050);
		first.simulateVehicles(50, trainPositionFrames(simulator));
		assertTrue(train.getIsOnRoute());
		final var authority = simulator.trainSignaling.authorityFor(train);
		assertNotNull(authority);

		depot.setUsePathBasedSignaling(false);
		final var route = depot.routes.getFirst();
		final var lastStop = route.getRoutePlatforms().removeLast();
		depot.writeRouteCache(simulator.routeIdMap);
		requestRefresh();
		assertEquals(DepotCommon.GeneratedStatus.TWO_PLATFORMS_REQUIRED, depot.getLastGeneratedStatus());
		assertSame(original, first.getSignalingPlan());
		assertSame(authority, simulator.trainSignaling.authorityFor(train));

		route.getRoutePlatforms().add(lastStop);
		depot.writeRouteCache(simulator.routeIdMap);
		requestRefresh();
		assertSame(authority, simulator.trainSignaling.authorityFor(train));
		finishMainRoute();
		assertNull(simulator.trainSignaling.authorityFor(train));
		assertEquals(SIMPLE, finish(first).status());
		assertEquals(SIMPLE, finish(second).status());
	}

	@Test
	void replacingOneSignalDoesNotRestoreItsOldPermission() {
		simulator.pathSignals.remove(ENTRANCE);
		simulator.pathSignals.set(ENTRANCE, false);
		requestRefresh();
		finishMainRoute();
		assertSharedSection(finish(first), false);
		assertSharedSection(finish(second), false);
	}

	@Test
	void invalidRailFailsGenerationInsteadOfDispatchingUnderSimpleSignals() throws Exception {
		requestRefresh();
		finishMainRoute();
		// Break one directed lookup after the main search. The return path remains possible.
		final var forward = simulator.positionsToRail.get(ENTRANCE.position());
		final Rail missing = forward.remove(EXIT.position());
		assertNotNull(missing);
		assertEquals(INVALID_RAIL, finish(first).status());
		assertEquals(INVALID_RAIL, finish(second).status());
		assertEquals(DepotCommon.GeneratedStatus.PATH_NOT_FOUND, depot.getLastGeneratedStatus());
		first.startGeneratingDepartures();
		assertFalse(first.addDeparture(1050));
		first.setUnlimitedVehicles(true);
		assertFalse(first.addDeparture(1050));
		((Data) simulator).setCurrentMillis(1000);
		final var train = parkedTrain();
		((Data) simulator).setCurrentMillis(1050);
		first.simulateVehicles(50, trainPositionFrames(simulator));
		assertFalse(train.getIsOnRoute());
		assertNull(simulator.trainSignaling.authorityFor(train));

		forward.put(EXIT.position(), missing);
		requestRefresh();
		finishMainRoute();
		assertSharedSection(finish(first), true);
		assertSharedSection(finish(second), true);
		assertEquals(DepotCommon.GeneratedStatus.SUCCESSFUL, depot.getLastGeneratedStatus());
		assertTrue(first.addDeparture(1100));
	}

	@Test
	void queuedRefreshUsesSettingsWhenTheSimulatorProcessesTheCommand() throws Exception {
		simulator.depots.add(depot);
		simulator.depotIdMap.put(depot.getId(), depot);
		final var request = new DepotOperationByIds();
		request.addDepotId(depot.getId());
		simulator.sendMessageC2S(new QueueObject<>(OperationProcessor.GENERATE_BY_DEPOT_IDS, request, null, null));

		// Simulator.run is drained before the command queue, even though this edit was enqueued later.
		simulator.run(() -> simulator.pathSignals.set(ENTRANCE, false));
		tickSimulator(simulator, 50);
		simulator.pathSignals.clear();
		for (int i = 0; i < 100 && (first.getSignalingPlan() == null || second.getSignalingPlan() == null); i++) {
			tickSimulator(simulator, 50);
		}
		assertEquals(DepotCommon.GeneratedStatus.SUCCESSFUL, depot.getLastGeneratedStatus());
		assertSharedSection(first.getSignalingPlan(), false);
		assertSharedSection(second.getSignalingPlan(), false);
	}

	@Test
	void depotOptionDefaultsOffAndRoundTripsInRequestsAndSavedFields() throws Exception {
		final Depot legacy = new Depot(TRAIN, simulator);
		assertFalse(legacy.getUsePathBasedSignaling());
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			out.packMapHeader(1).packString("repeatInfinitely").packBoolean(true);
			try (final var in = MessagePack.newDefaultUnpacker(out.toByteArray())) {
				final Depot old = Depot.decodeAllSaved(in, simulator);
				assertTrue(old.getRepeatInfinitely());
				assertFalse(old.getUsePathBasedSignaling());
			}
		}
		depot.setFrequency(0, 2);
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			new DepotCommon.Request(depot).encodeNetwork(out);
			try (final var in = MessagePack.newDefaultUnpacker(out.toByteArray())) {
				assertTrue(legacy.applyRequestFields(DepotCommon.Request.decodeNetwork(in)));
				assertTrue(legacy.getUsePathBasedSignaling());
			}
		}
		try (final var out = MessagePack.newDefaultBufferPacker()) {
			legacy.encodeAllSaved(out);
			try (final var in = MessagePack.newDefaultUnpacker(out.toByteArray())) {
				assertTrue(Depot.decodeAllSaved(in, simulator).getUsePathBasedSignaling());
			}
		}
	}

	@Test
	void disabledDepotIgnoresSignalsAndKeepsItsModeUntilTheNextRequest() {
		depot.setUsePathBasedSignaling(false);
		requestRefresh();
		depot.setUsePathBasedSignaling(true);
		finishMainRoute();
		final var simple = finish(first);
		assertEquals(SIMPLE, simple.status());
		assertTrue(simple.signalPassages().isEmpty());
		assertNull(simple.routes());
		assertEquals(SIMPLE, finish(second).status());
		assertTrue(first.addDeparture(1050));

		requestRefresh();
		finishMainRoute();
		assertSharedSection(finish(second), true);
		depot.setUsePathBasedSignaling(false);
		assertSharedSection(finish(first), true);
		requestRefresh();
		finishMainRoute();
		assertEquals(SIMPLE, finish(first).status());
		assertEquals(SIMPLE, finish(second).status());
	}

	@Test
	void signalsOnTheFeederOrReturnCannotQualifyTheMainRoute() {
		simulator.pathSignals.clear();
		simulator.pathSignals.set(new SignalLocation(node(80, 0), Angle.E), true);
		simulator.pathSignals.set(new SignalLocation(node(300, 0), Angle.W), true);
		requestRefresh();
		finishMainRoute();
		for (Siding siding : new Siding[]{first, second}) {
			final var invalid = finish(siding);
			assertFalse(invalid.signalPassages().isEmpty());
			assertEquals(NO_MAIN_ROUTE_SIGNAL, invalid.status());
			assertFalse(siding.addDeparture(1050));
		}
		assertEquals(DepotCommon.GeneratedStatus.PATH_NOT_FOUND, depot.getLastGeneratedStatus());

		// The first platform rail is shared with the departure leg.
		simulator.pathSignals.set(ENTRANCE, false);
		requestRefresh();
		finishMainRoute();
		assertEquals(PATH_BASED, finish(first).status());
		assertEquals(PATH_BASED, finish(second).status());
		assertEquals(DepotCommon.GeneratedStatus.SUCCESSFUL, depot.getLastGeneratedStatus());
	}

	private Depot moveSecondSidingToNewDepot() {
		final Depot other = new Depot(TRAIN, simulator);
		other.setUseRealTime(true);
		other.getRouteIds().addAll(depot.getRouteIds());
		other.writeRouteCache(simulator.routeIdMap);
		assertTrue(depot.savedRails.remove(second));
		other.savedRails.add(second);
		((SidingCommon) second).bindArea(other);
		return other;
	}

	@Test
	void aPartialRefreshKeepsTheOtherDepotsUnsplitRouteUntilBothRefresh() throws Exception {
		final Depot other = moveSecondSidingToNewDepot();
		other.setUsePathBasedSignaling(true);
		final SignalLocation end = new SignalLocation(node(380, 0), Angle.E);
		simulator.pathSignals.set(end, false);
		simulator.pathSignals.remove(EXIT);
		Depot.generateDepots(simulator, ObjectArrayList.of(depot, other));
		for (int i = 0; i < 20; i++) other.tick();
		finishMainRoute();
		final var original = finish(first);
		finish(second);
		assertTrue(original.routes().blocks().stream().anyMatch(block ->
				ENTRANCE.equals(block.endpoints().entrance()) && end.equals(block.endpoints().exit())));

		first.startGeneratingDepartures();
		assertTrue(first.addDeparture(1050));
		((Data) simulator).setCurrentMillis(1000);
		final var train = parkedTrain();
		((Data) simulator).setCurrentMillis(1050);
		first.simulateVehicles(50, trainPositionFrames(simulator));
		final var authority = simulator.trainSignaling.authorityFor(train);
		assertNotNull(authority);

		simulator.pathSignals.set(EXIT, true);
		Depot.generateDepots(simulator, ObjectArrayList.of(other));
		for (int i = 0; i < 20; i++) other.tick();
		assertNull(second.getSignalingPlan());
		assertSharedSection(finish(second), true);
		assertSame(original, first.getSignalingPlan());
		assertSame(authority, simulator.trainSignaling.authorityFor(train));

		Depot.generateDepots(simulator, ObjectArrayList.of(depot, other));
		simulator.pathSignals.remove(EXIT); // Neither pending search should see this edit.
		for (int i = 0; i < 20; i++) other.tick();
		finishMainRoute();
		assertNull(simulator.trainSignaling.authorityFor(train));
		assertSharedSection(finish(first), true);
		assertSharedSection(finish(second), true);
	}

	@Test
	void oneRequestCanRefreshTwoDepotsOnTheSameMainRouteInDifferentModes() {
		final Depot simple = moveSecondSidingToNewDepot();

		Depot.generateDepots(simulator, ObjectArrayList.of(simple, depot));
		simple.setUsePathBasedSignaling(true);
		depot.setUsePathBasedSignaling(false);
		simulator.pathSignals.clear();
		for (int i = 0; i < 20; i++) simple.tick();
		finishMainRoute();
		assertEquals(SIMPLE, finish(second).status());
		assertSharedSection(finish(first), true);
		assertEquals(DepotCommon.GeneratedStatus.SUCCESSFUL, simple.getLastGeneratedStatus());
		assertEquals(DepotCommon.GeneratedStatus.SUCCESSFUL, depot.getLastGeneratedStatus());
	}
}
