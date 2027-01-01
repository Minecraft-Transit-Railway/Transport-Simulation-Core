package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.*;
import static org.mtr.core.data.SidingSignalingPlan.SignalingMode.*;
import static org.mtr.core.data.TransportMode.TRAIN;

final class SidingSignalingPlanTest {
	@TempDir Path temporaryDirectory;

	private static Position node(int x) {
		return new Position(x, 0, 0);
	}

	private Simulator newSimulator() {
		return new Simulator("line", new String[]{"line"}, temporaryDirectory, false);
	}

	static final class Line {
		final Simulator simulator;
		final Platform firstPlatform;
		final Platform lastPlatform;
		final Depot depot;
		final Siding siding;
		final SignalLocation signal;

		Line(Simulator simulator, int origin, int sidingEnd, boolean reversePlatform, boolean shortExit) {
			this.simulator = simulator;
			signal = new SignalLocation(node(origin + 130), Angle.E);
			place(simulator, savedRail(origin, origin + sidingEnd, true));
			if (sidingEnd != 100) placeOrdinaryRail(simulator, origin + sidingEnd, origin + 100);
			place(simulator, reversePlatform ? savedRail(origin + 130, origin + 100, false) : savedRail(origin + 100, origin + 130, false));
			if (shortExit) {
				placeOrdinaryRail(simulator, origin + 130, origin + 140);
				placeOrdinaryRail(simulator, origin + 140, origin + 180);
			} else {
				placeOrdinaryRail(simulator, origin + 130, origin + 180);
			}
			place(simulator, savedRail(origin + 180, origin + 210, false));
			firstPlatform = simulator.platforms.stream().filter(platform -> platform.containsPos(node(origin + 100))).findFirst().orElseThrow();
			lastPlatform = simulator.platforms.stream().filter(platform -> platform.containsPos(node(origin + 210))).findFirst().orElseThrow();
			firstPlatform.setDwellTime(10000);
			lastPlatform.setDwellTime(10000);
			final Depot.Fields depotFields = new Depot.Fields();
			depotFields.id = 20 + origin;
			depotFields.transportMode = TRAIN;
			depot = new Depot(depotFields, simulator);
			depot.setUseRealTime(true);
			depot.setUsePathBasedSignaling(true);
			siding = simulator.sidings.stream().filter(candidate -> candidate.containsPos(node(origin))).findFirst().orElseThrow();
			siding.setMaxVehicles(1);
			siding.setAcceleration(Siding.ACCELERATION_DEFAULT);
			siding.setDeceleration(Siding.ACCELERATION_DEFAULT);
			siding.setVehicleCars(ObjectArrayList.of(new VehicleCar("probe", 10, 2, 100, 0, 0, 0, 0)));
			((SidingCommon) siding).bindArea(depot);
		}

		void findMainRoute() {
			findMainRoute(lastPlatform);
		}

		void findMainRoute(Platform... destinations) {
			((SidingCommon) siding).bindArea(depot);
			final var search = new ObjectArrayList<SidingPathFinder<Platform, Platform>>();
			Platform startPlatform = firstPlatform;
			for (Platform destination : destinations) {
				search.add(new SidingPathFinder<>(simulator, startPlatform, destination, search.size()));
				startPlatform = destination;
			}
			for (int i = 0; i < 100 && !search.isEmpty(); i++) {
				SidingPathFinder.findPathTick(depot.getPath(), search, 0, () -> {}, (start, end) -> fail("No main route"));
			}
			assertTrue(search.isEmpty());
			depot.writePathCache();
		}

		SidingSignalingPlan refresh() {
			return refresh(lastPlatform);
		}

		SidingSignalingPlan refresh(Platform destination) {
			siding.generateRoute(firstPlatform, destination, 1, 0);
			assertNull(siding.getSignalingPlan());
			siding.iterateVehicles(vehicle -> fail("Previous run survived regeneration"));
			for (int i = 0; i < 100 && siding.getSignalingPlan() == null; i++) assertFalse(siding.tick());
			assertNotNull(siding.getSignalingPlan());
			return siding.getSignalingPlan();
		}

		Vehicle spawn() {
			siding.simulateVehicles(50, null);
			final var vehicles = new ObjectArrayList<Vehicle>();
			siding.iterateVehicles(vehicles::add);
			assertEquals(1, vehicles.size());
			return vehicles.getFirst();
		}
	}

	@Test void mainClassesAreCompiledOutsideTheTestOutput() {
		for (final Class<?> type : List.of(Siding.class, Vehicle.class, VehicleExtraData.class, Simulator.class, SidingSignalingPlan.class, VehiclePathLayout.class)) {
			assertEquals(Rail.class.getProtectionDomain().getCodeSource().getLocation(), type.getProtectionDomain().getCodeSource().getLocation());
			assertNotEquals(getClass().getProtectionDomain().getCodeSource().getLocation(), type.getProtectionDomain().getCodeSource().getLocation());
		}
	}

	@Test void defaultParkingIsNotAPublishedRoute() {
		final Line line = new Line(newSimulator(), 0, 80, false, false);
		line.simulator.railNodes.setSignal(line.signal, PathSignalConfiguration.EXCLUSIVE);
		line.siding.init();
		assertNull(line.siding.getSignalingPlan());
		assertEquals(1, line.spawn().getVehicleExtraData().immutablePath.size());
	}

	@Test void generatedRouteAndUnmovedVehicleUseOnePublishedPath() {
		final Line line = new Line(newSimulator(), 0, 80, false, false);
		line.siding.init();
		line.findMainRoute();
		line.simulator.railNodes.setSignal(line.signal, PathSignalConfiguration.EXCLUSIVE);
		final SidingSignalingPlan plan = line.refresh();
		assertEquals(PATH_BASED, plan.mode());
		assertEquals(List.of(new SidingSignalingPlan.SignalPassage(2, line.signal)), plan.signalPassages());
		final Vehicle vehicle = line.spawn();
		assertFalse(vehicle.getIsOnRoute());
		final VehicleExtraData data = vehicle.getVehicleExtraData();
		assertSame(plan.vehiclePath().path(), data.immutablePath);
		assertEquals(10, data.immutablePath.size());
		assertEquals(420, data.getTotalDistance(), 1E-8);
		assertEquals(130, data.immutablePath.get(2).getEndDistance(), 1E-8);
		assertTrue(data.immutablePath.get(4).isOppositeRail(data.immutablePath.get(5)));
		assertTrue(data.copy(0).immutablePath.size() < plan.vehiclePath().path().size());
		line.depot.setUsePathBasedSignaling(false);
		line.depot.writePathCache();
		line.siding.writePathCache();
		line.siding.clearIdleVehicles();
		assertSame(plan, line.siding.getSignalingPlan());
		assertSame(data.immutablePath, line.spawn().getVehicleExtraData().immutablePath);
		final SidingSignalingPlan refreshed = line.refresh();
		assertNotSame(plan, refreshed);
		assertEquals(SIMPLE, refreshed.mode());
		assertSame(refreshed.vehiclePath().path(), line.spawn().getVehicleExtraData().immutablePath);
	}

	@Test void initialGenerationCanCompleteBeforeTheFirstVehicleExists() {
		final Line line = new Line(newSimulator(), 0, 80, false, false);
		line.findMainRoute();
		line.simulator.railNodes.setSignal(line.signal, PathSignalConfiguration.EXCLUSIVE);
		line.simulator.railNodes.setSignal(new SignalLocation(node(130), Angle.W), PathSignalConfiguration.EXCLUSIVE);
		final SidingSignalingPlan plan = line.refresh();
		assertEquals(PATH_BASED, plan.mode());
		assertEquals(6, plan.signalPassages().getLast().incomingPathIndex());
		line.siding.init();
		assertSame(plan, line.siding.getSignalingPlan());
		assertSame(plan.vehiclePath().path(), line.spawn().getVehicleExtraData().immutablePath);
	}

	@Test void aSignalFacingAwayFromTheLineDoesNotQualifyTheMainRoute() {
		final Line line = new Line(newSimulator(), 0, 80, false, false);
		line.siding.init();
		line.findMainRoute();
		line.simulator.railNodes.setSignal(new SignalLocation(node(130), Angle.N), PathSignalConfiguration.EXCLUSIVE);
		assertEquals("no_main_route_signal", line.refresh().errorKey());
	}

	@Test void aTurnbackArrivalCountsAsARealSignalBeforeEndpointSubstitution() {
		final Line line = new Line(newSimulator(), 0, 80, false, false);
		line.siding.init();
		line.findMainRoute();
		final SignalLocation terminal = new SignalLocation(node(210), Angle.E);
		line.simulator.railNodes.setSignal(terminal, PathSignalConfiguration.EXCLUSIVE);
		final SidingSignalingPlan plan = line.refresh();
		assertEquals(PATH_BASED, plan.mode());
		assertEquals(List.of(new SidingSignalingPlan.SignalPassage(4, terminal)), plan.signalPassages());
	}

	@Test void aPathMayStartWithTwoAdjacentSavedRails() {
		final Line line = new Line(newSimulator(), 0, 100, true, false);
		line.siding.init();
		line.findMainRoute();
		line.simulator.railNodes.setSignal(line.signal, PathSignalConfiguration.EXCLUSIVE);
		final SidingSignalingPlan plan = line.refresh();
		assertEquals(PATH_BASED, plan.mode());
		assertEquals(1, plan.signalPassages().getFirst().incomingPathIndex());
		assertEquals(130, plan.vehiclePath().path().get(1).getEndDistance(), 1E-8);
		assertSame(plan.vehiclePath().path(), line.spawn().getVehicleExtraData().immutablePath);
	}

	@Test void aFailedRefreshCanNeverContinueUsingTheLastPlan() {
		final Line line = new Line(newSimulator(), 0, 80, false, false);
		line.siding.init();
		line.findMainRoute();
		line.simulator.railNodes.setSignal(line.signal, PathSignalConfiguration.EXCLUSIVE);
		assertEquals(PATH_BASED, line.refresh().mode());
		line.spawn();
		final Platform unreachable = new Platform(node(600), node(650), TRAIN, line.simulator);
		line.siding.generateRoute(unreachable, line.lastPlatform, 1, 0);
		for (int i = 0; i < 100; i++) assertFalse(line.siding.tick());
		assertNull(line.siding.getSignalingPlan());
		final Vehicle parked = line.spawn();
		assertFalse(parked.getIsOnRoute());
		assertEquals(1, parked.getVehicleExtraData().immutablePath.size());
		assertEquals(PATH_BASED, line.refresh().mode());
	}

	@Test void theSameSignalMayAppearBothBeforeAndAtTheEndOfTheRepeatedPath() {
		final Line line = new Line(newSimulator(), 0, 80, false, false);
		line.siding.init();
		line.depot.setRepeatInfinitely(true);
		line.findMainRoute();
		final var search = new ObjectArrayList<SidingPathFinder<Platform, Platform>>();
		search.add(new SidingPathFinder<>(line.simulator, line.lastPlatform, line.firstPlatform, 1));
		for (int i = 0; i < 100 && !search.isEmpty(); i++) {
			SidingPathFinder.findPathTick(line.depot.getPath(), search, 0, () -> {}, (start, end) -> fail("No return route"));
		}
		assertTrue(search.isEmpty());
		line.depot.writePathCache();
		line.simulator.railNodes.setSignal(line.signal, PathSignalConfiguration.EXCLUSIVE);
		line.siding.generateRoute(line.firstPlatform, null, 1, 0);
		for (int i = 0; i < 100 && line.siding.getSignalingPlan() == null; i++) assertFalse(line.siding.tick());
		final SidingSignalingPlan plan = line.siding.getSignalingPlan();
		assertNotNull(plan);
		assertEquals(PATH_BASED, plan.mode());
		final VehicleExtraData data = line.spawn().getVehicleExtraData();
		assertSame(plan.vehiclePath().path(), data.immutablePath);
		assertEquals(3, data.getRepeatIndex1());
		assertEquals(9, data.getRepeatIndex2());
		assertEquals(9, plan.vehiclePath().physicalRailCount());
		assertEquals(10, data.immutablePath.size());
		assertEquals(Double.MAX_VALUE, data.immutablePath.getLast().getEndDistance());
		assertEquals(data.immutablePath.get(8).getEndDistance(), data.getTotalDistance());
		assertEquals(List.of(new SidingSignalingPlan.SignalPassage(2, line.signal),
				new SidingSignalingPlan.SignalPassage(8, line.signal)), plan.signalPassages());
	}

	@Test void missingPhysicalRailIsNotAValidUnsignaledRoute() {
		final Line line = new Line(newSimulator(), 0, 80, false, false);
		line.siding.init();
		line.findMainRoute();
		line.depot.setUsePathBasedSignaling(false);
		final SidingSignalingPlan plan = line.refresh();
		assertEquals(SIMPLE, plan.mode());
		line.simulator.positionsToRail.get(node(130)).remove(node(180));
		assertEquals("invalid_rail", SidingSignalingPlan.compile(line.simulator, plan.vehiclePath(), line.simulator.railNodes.signalSnapshot(false), 2, 5).errorKey());
	}
}
