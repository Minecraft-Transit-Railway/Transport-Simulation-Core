package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.simulation.SimulatorTestSupport;
import org.mtr.core.tool.Angle;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.place;
import static org.mtr.core.data.TransportMode.TRAIN;

/** Inspect and step the actual simulator without widening the production API for tests. */
final class TrainSimulationTestSupport {
	private TrainSimulationTestSupport() {
	}

	// MTR's M-Train Mini. The two outer coupler paddings do not count toward the 40 m consist.
	static ObjectArrayList<VehicleCar> fourCarMTrainMini() {
		return ObjectArrayList.of(
				new VehicleCar("m_train_mini_cab_1", 10, 2, 0, -1, 5, 1, 0),
				new VehicleCar("m_train_mini_trailer", 10, 2, 0, -5, 5, 0, 0),
				new VehicleCar("m_train_mini_trailer", 10, 2, 0, -5, 5, 0, 0),
				new VehicleCar("m_train_mini_cab_2", 10, 2, 0, -5, 1, 0, 1));
	}

	static void tickSimulator(Simulator simulator, long millis) {
		SimulatorTestSupport.step(simulator, millis);
	}

	static Vehicle manualTrain(Simulator simulator, Siding siding) {
		siding.setIsManual(true);
		siding.setMaxManualSpeed(80.0 / 3600);
		siding.setManualToAutomaticTime(4000);
		tickSimulator(simulator, 50);
		final var trains = new ObjectArrayList<Vehicle>();
		siding.iterateVehicles(trains::add);
		assertEquals(1, trains.size());
		return trains.getFirst();
	}

	enum DriverAction { POWER, DOORS_OR_ATO, LEAVE }

	static void driverAction(Vehicle train, DriverAction action) {
		final boolean driving = action != DriverAction.LEAVE;
		final boolean toggle = action == DriverAction.DOORS_OR_ATO;
		final int presses = action == DriverAction.POWER ? VehicleCommon.MAX_POWER_LEVEL - train.getVehicleExtraData().getPowerLevel() : 1;
		for (int press = 0; press < presses; press++) train.updateRidingEntities(ObjectArrayList.of(new VehicleRidingEntity(
				new UUID(1, 2), driving ? 0 : -1, 0, 0, 0, false, driving, action == DriverAction.POWER, false, toggle, toggle, false)));
	}

	static double readVehicleNumber(Vehicle train, String name) {
		try {
			for (Class<?> type = train.getClass(); type != null; type = type.getSuperclass()) {
				try {
					final var field = type.getDeclaredField(name);
					field.setAccessible(true);
					return ((Number) field.get(train)).doubleValue();
				} catch (NoSuchFieldException ignored) {}
			}
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
		throw new AssertionError(name);
	}

	static ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> trainPositionFrames(Simulator simulator) {
		return SimulatorTestSupport.trainPositionFrames(simulator);
	}

	static Position node(int x, int z) { return new Position(x, 0, z); }

	static void connect(Simulator simulator, Position from, Position to) {
		place(simulator, Rail.newRail(from, Angle.E, to, Angle.W, Rail.Shape.QUADRATIC,
				0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
				80, 80, false, false, true, false, true, TRAIN));
	}

	static void approach(Simulator simulator, int z) {
		approach(simulator, z, 130);
	}

	static void approach(Simulator simulator, int z, int platformExit) {
		place(simulator, Rail.newSidingRail(node(0, z), Angle.E, node(80, z), Angle.W, Rail.Shape.QUADRATIC,
				0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TRAIN));
		connect(simulator, node(80, z), node(platformExit - 40, z));
		place(simulator, Rail.newPlatformRail(node(platformExit - 40, z), Angle.E, node(platformExit, z), Angle.W, Rail.Shape.QUADRATIC,
				0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TRAIN));
		simulator.railNodes.setSignal(new SignalLocation(node(platformExit, z), Angle.E), PathSignalConfiguration.EXCLUSIVE);
	}

	static Vehicle schedule(Simulator simulator, int z, long departure) {
		return schedule(simulator, z, departure, 130);
	}

	static Vehicle schedule(Simulator simulator, int z, long departure, int platformExit) {
		return schedule(simulator, z, departure, platformExit, 350);
	}

	static Vehicle schedule(Simulator simulator, int z, long departure, int platformExit, int finalExit) {
		return schedule(simulator, z, departure, platformExit, finalExit, SidingSignalingPlan.SignalingMode.PATH_BASED);
	}

	static Vehicle schedule(Simulator simulator, int z, long departure, int platformExit, int finalExit, SidingSignalingPlan.SignalingMode expectedMode) {
		final var siding = simulator.sidings.stream().filter(s -> s.containsPos(node(0, z))).findFirst().orElseThrow();
		final var first = simulator.platforms.stream().filter(p -> p.containsPos(node(platformExit - 40, z))).findFirst().orElseThrow();
		final var last = simulator.platforms.stream().filter(p -> p.containsPos(node(finalExit, 0))).findFirst().orElseThrow();
		first.setDwellTime(10000);
		last.setDwellTime(10000);
		final var fields = new Depot.Fields();
		fields.id = z + 10;
		fields.transportMode = TRAIN;
		final Depot depot = new Depot(fields, simulator);
		depot.setUseRealTime(true);
		depot.setUsePathBasedSignaling(expectedMode == SidingSignalingPlan.SignalingMode.PATH_BASED);
		((SidingCommon) siding).bindArea(depot);
		siding.setVehicleCars(fourCarMTrainMini());
		siding.setMaxVehicles(1);
		siding.setAcceleration(Siding.ACCELERATION_DEFAULT);
		siding.setDeceleration(Siding.ACCELERATION_DEFAULT);
		siding.setDelayedVehicleReduceDwellTimePercentage(0);
		siding.setEarlyVehicleIncreaseDwellTime(false);
		final var search = ObjectArrayList.of(new SidingPathFinder<>(simulator, first, last, 0));
		for (int i = 0; i < 100 && !search.isEmpty(); i++) {
			SidingPathFinder.findPathTick(depot.getPath(), search, 0, () -> {}, (start, end) -> fail("No main route"));
		}
		assertTrue(search.isEmpty());
		depot.writePathCache();
		siding.init();
		siding.generateRoute(first, last, 1, 0);
		for (int i = 0; i < 100 && siding.getSignalingPlan() == null; i++) siding.tick();
		assertEquals(expectedMode, siding.getSignalingPlan().mode());
		siding.startGeneratingDepartures();
		assertTrue(siding.addDeparture(departure));
		siding.simulateVehicles(50, null);
		final var vehicles = new ObjectArrayList<Vehicle>();
		siding.iterateVehicles(vehicles::add);
		return vehicles.getFirst();
	}

	static SignalModification colorEdit(Rail rail, int color, boolean add) {
		final var edit = new SignalModification(rail.getPosition1(), rail.getPosition2(), false);
		if (add) edit.putColorToAdd(color);
		else edit.putColorToRemove(color);
		return edit;
	}

	static boolean canEditColors(Simulator simulator, SignalModification... edits) {
		return SignalModification.canApply(simulator, List.of(edits));
	}

	static boolean applyColors(Simulator simulator, SignalModification... edits) {
		return SignalModification.tryApply(simulator, List.of(edits)) != null;
	}
}
