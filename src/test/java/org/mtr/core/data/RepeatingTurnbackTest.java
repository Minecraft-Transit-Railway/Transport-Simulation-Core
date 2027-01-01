package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.*;
import static org.mtr.core.data.TrainSimulationTestSupport.*;
import static org.mtr.core.data.TransportMode.TRAIN;

final class RepeatingTurnbackTest {
	@TempDir Path directory;
	private int trial;

	static final class Shuttle {
		final Simulator simulator;
		final Siding siding;
		Vehicle train;
		final int nearExit;
		final VehiclePathLayout layout;

		Shuttle(Path world, boolean turnAtSeam, int nearLength, boolean colorPlatform) {
			simulator = new Simulator("line", new String[]{"line"}, world, false);
			nearExit = 180 + nearLength;
			place(simulator, savedRail(0, 80, true));
			placeOrdinaryRail(simulator, 80, 180);
			place(simulator, savedRail(180, nearExit, false));
			placeOrdinaryRail(simulator, nearExit, 340);
			placeOrdinaryRail(simulator, 340, 460);
			place(simulator, savedRail(460, 520, false));
			if (colorPlatform) {
				final var color = new SignalModification(node(460, 0), node(520, 0), false);
				color.putColorToAdd(7);
				rail(460, 520).applyModification(color);
			}
			for (Angle direction : new Angle[]{Angle.E, Angle.W}) {
				simulator.railNodes.setSignal(new SignalLocation(node(340, 0), direction), PathSignalConfiguration.MOVING_BLOCK);
			}
			final Route route = new Route(TRAIN, simulator);
			for (int x : turnAtSeam ? new int[]{520, 180, 520} : new int[]{180, 520, 180}) {
				final var platform = simulator.platforms.stream().filter(p -> p.containsPos(node(x, 0))).findFirst().orElseThrow();
				platform.setDwellTime(10000);
				final RoutePlatformData stop = new RoutePlatformData(platform.getId());
				stop.platform = platform;
				route.getRoutePlatforms().add(stop);
			}
			final Depot depot = new Depot(TRAIN, simulator);
			depot.setUsePathBasedSignaling(true);
			depot.setRepeatInfinitely(true);
			depot.setUseRealTime(true);
			simulator.routeIdMap.put(route.getId(), route);
			depot.getRouteIds().add(route.getId());
			depot.writeRouteCache(simulator.routeIdMap);
			siding = simulator.sidings.iterator().next();
			siding.setVehicleCars(fourCarMTrainMini());
			siding.setMaxVehicles(1);
			siding.setAcceleration(Siding.ACCELERATION_DEFAULT);
			siding.setDeceleration(Siding.ACCELERATION_DEFAULT);
			((SidingCommon) siding).bindArea(depot);
			depot.savedRails.add(siding);
			depot.init();
			Depot.generateDepots(simulator, ObjectArrayList.of(depot));
			for (int i = 0; i < 100 && siding.getSignalingPlan() == null; i++) {
				depot.tick();
				siding.tick();
			}
			assertEquals(DepotCommon.GenerationResult.SUCCESSFUL, depot.getGenerationResult());
			final var plan = siding.getSignalingPlan();
			assertEquals(SidingSignalingPlan.SignalingMode.PATH_BASED, plan.mode());
			layout = plan.vehiclePath();
			final int last = layout.repeatEndIndex() - 1;
			assertEquals(turnAtSeam, layout.path().get(last).isOppositeRail(layout.path().get(layout.repeatStartIndex())));
			((Data) simulator).setCurrentMillis(1000);
			siding.startGeneratingDepartures();
		}

		void spawn() {
			siding.simulateVehicles(50, null);
			final ObjectArrayList<Vehicle> vehicles = new ObjectArrayList<>();
			siding.iterateVehicles(vehicles::add);
			train = vehicles.getFirst();
			train.simulate(50, trainPositionFrames(simulator), null);
		}

		void tick() throws Exception { tickSimulator(simulator, 50); }
		double head() { return readVehicleNumber(train, "railProgress"); }
		TrainSignaling.MovementAuthority authority() { return simulator.trainSignaling.authorityFor(train); }
		Rail rail(int start, int end) { return Data.tryGet(simulator.positionsToRail, node(start, 0), node(end, 0)); }
	}

	private Shuttle scheduledShuttle(boolean atSeam, int length, boolean colorPlatform) throws Exception {
		final var line = new Shuttle(directory.resolve("shuttle" + trial++), atSeam, length, colorPlatform);
		assertTrue(line.siding.addDeparture(1050));
		line.spawn();
		line.tick();
		assertTrue(line.train.getIsOnRoute());
		assertNotNull(line.authority());
		return line;
	}

	private void runShuttle(boolean atSeam, int length) throws Exception {
		for (int millis : new int[]{50, 1000}) runShuttle(atSeam, length, millis);
	}

	private void runShuttle(boolean atSeam, int length, int millis) throws Exception {
		final var line = scheduledShuttle(atSeam, length, false);
		int turns = 0;
		int maxActive = 0;
		int step = 0;
		while (line.train.completedLaps() < 4 && step++ < 10000) {
			final boolean before = line.train.getReversed();
			tickSimulator(line.simulator, millis);
			assertTrue(line.head() <= line.authority().reservedRouteLimit() + 1E-7);
			maxActive = Math.max(maxActive, line.authority().activeUseCount());
			if (before != line.train.getReversed()) {
				turns++;
				final double target = line.train.getVehicleExtraData().getStoppingPoint();
				assertTrue(target >= line.head(), "head=" + line.head() + " target=" + target);
				final var frame = trainPositionFrames(line.simulator).getLast();
				if (line.train.getReversed()) {
					assertNotNull(Data.tryGet(frame, node(460, 0), node(520, 0)));
				} else {
					assertNotNull(Data.tryGet(frame, node(180, 0), node(line.nearExit, 0)));
					// The startUp nudge alone is below the unshared occupancy tolerance.
					assertEquals(length < 40, Data.tryGet(frame, node(line.nearExit, 0), node(340, 0)) != null);
					if (length == 40) {
						final double restart = line.layout.path().get(line.layout.repeatStartIndex()).getStartDistance();
						assertEquals(restart + SidingCommon.ACCELERATION_DEFAULT, line.head(), 1E-8);
						assertTrue(line.rail(line.nearExit, 340).isPathProtected());
					}
				}
				assertTrue(line.train.getReversed() ? line.rail(460, 520).isPathProtected() : line.rail(180, line.nearExit).isPathProtected());
			}
		}
		assertEquals(4, line.train.completedLaps());
		assertEquals(atSeam ? 9 : 8, turns);
		assertTrue(maxActive <= 2);
		line.siding.clearVehicles();
		assertNull(line.authority());
		for (Rail rail : line.simulator.rails) assertFalse(rail.isPathProtected());
	}

	@Test void reversalAtTheRepeatBoundary() throws Exception { runShuttle(true, 60); }
	@Test void reversalInsideTheLoop() throws Exception { runShuttle(false, 60); }
	@Test void theRepositionedHeadStartsOnTheSeam() throws Exception { runShuttle(false, 40); }
	@Test void theRepositionedBodyStraddlesTheSeam() throws Exception { runShuttle(false, 30); }

	@Test void aColoredSeamRetainsItsArrivalAndRetriesTheWholeReturn() throws Exception {
		final var line = scheduledShuttle(true, 60, true);
		for (int i = 0; i < 3000 && line.head() != line.layout.totalDistance(); i++) line.tick();
		assertEquals(line.layout.totalDistance(), line.head());
		assertEquals(0, line.train.completedLaps());
		final long arrival = line.authority().grantedThrough();
		assertTrue(line.rail(460, 520).isPathProtected());
		assertFalse(line.rail(340, 460).isPathProtected());
		for (int step = 0; step < 300; step++) {
			final var body = new VehiclePosition();
			body.addSegment(60, 100, Long.MAX_VALUE);
			trainPositionFrames(line.simulator).getLast().computeIfAbsent(node(340, 0), ignored ->
					new Object2ObjectAVLTreeMap<>()).put(node(460, 0), body);
			line.tick();
			assertEquals(arrival, line.authority().grantedThrough());
			assertEquals(0, line.train.completedLaps());
			assertEquals(line.layout.totalDistance(), line.head());
			assertTrue(line.rail(460, 520).isPathProtected());
			assertFalse(line.rail(340, 460).isPathProtected());
		}
		assertTrue(line.train.getVehicleExtraData().getDoorMultiplier() > 0);
		for (int i = 0; i < 250 && line.train.completedLaps() == 0; i++) line.tick();
		assertEquals(1, line.train.completedLaps());
		assertTrue(line.train.getReversed());
		assertEquals(arrival + 1, line.authority().grantedThrough());
		assertTrue(line.rail(460, 520).isPathProtected());
		assertTrue(line.rail(340, 460).isPathProtected());
		for (int i = 0; i < 600 && line.rail(460, 520).isPathProtected(); i++) line.tick();
		assertFalse(line.rail(460, 520).isPathProtected());
	}

	@Test void editRepeatedTurnbackBeforeDuringAndAfterReversal() throws Exception {
		for (boolean atSeam : new boolean[]{true, false}) {
			final var line = new Shuttle(directory.resolve("edit" + trial++), atSeam, 60, false);
			final var sim = line.simulator;
			assertTrue(line.siding.addDeparture(1050));
			line.spawn();
			line.tick();
			final var authority = line.authority();
			final var platform = line.rail(460, 520);
			assertTrue(applyColors(sim, colorEdit(platform, 7, true)));
			final var remove = colorEdit(platform, 7, false);
			int reversals = 0;
			boolean reopened = false, sawClosing = false;
			for (int i = 0; i < 6500 && reversals < 3; i++) {
				final boolean before = line.train.getReversed();
				line.tick();
				if (platform.isPathProtected()) {
					assertFalse(canEditColors(sim, remove));
					if (!before && line.train.getVehicleExtraData().getDoorMultiplier() < 0 && authority.activeUseCount() > 1) sawClosing = true;
				}
				if (!before && line.train.getReversed()) {
					reversals++;
					assertTrue(platform.isPathProtected());
					assertFalse(applyColors(sim, remove));
				}
				if (reversals == 1 && !reopened && canEditColors(sim, remove)) {
					assertTrue(applyColors(sim, remove));
					assertTrue(applyColors(sim, colorEdit(platform, 7, true)));
					reopened = true;
				}
			}
			assertTrue(reopened);
			assertEquals(3, reversals);
			assertSame(authority, line.authority());
			assertTrue(sawClosing);
		}
	}
}
