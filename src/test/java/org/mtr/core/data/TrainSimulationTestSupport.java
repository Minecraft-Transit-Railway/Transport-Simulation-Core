package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.util.List;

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

	static void tickSimulator(Simulator simulator, long millis) throws ReflectiveOperationException {
		final var tick = Simulator.class.getDeclaredMethod("tick", long.class);
		tick.setAccessible(true);
		tick.invoke(simulator, millis);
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

	@SuppressWarnings("unchecked")
	static ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> trainPositionFrames(Simulator simulator) throws ReflectiveOperationException {
		final var field = Simulator.class.getDeclaredField("vehiclePositions");
		field.setAccessible(true);
		return (ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>>)
				((List<?>) field.get(simulator)).get(TransportMode.TRAIN.ordinal());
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
		simulator.pathSignals.set(new SignalLocation(node(platformExit, z), Angle.E), false);
	}

	static Vehicle schedule(Simulator simulator, int z, long departure) {
		return schedule(simulator, z, departure, 130);
	}

	static Vehicle schedule(Simulator simulator, int z, long departure, int platformExit) {
		return schedule(simulator, z, departure, platformExit, 350);
	}

	static Vehicle schedule(Simulator simulator, int z, long departure, int platformExit, int finalExit) {
		return schedule(simulator, z, departure, platformExit, finalExit, SidingSignalingPlan.Status.PATH_BASED);
	}

	static Vehicle schedule(Simulator simulator, int z, long departure, int platformExit, int finalExit, SidingSignalingPlan.Status expectedStatus) {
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
		depot.setUsePathBasedSignaling(expectedStatus == SidingSignalingPlan.Status.PATH_BASED);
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
		assertEquals(expectedStatus, siding.getSignalingPlan().status());
		siding.startGeneratingDepartures();
		assertTrue(siding.addDeparture(departure));
		siding.simulateVehicles(50, null);
		final var vehicles = new ObjectArrayList<Vehicle>();
		siding.iterateVehicles(vehicles::add);
		return vehicles.getFirst();
	}
}
