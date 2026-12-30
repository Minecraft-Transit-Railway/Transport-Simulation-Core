package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.simulation.Simulator;

import java.util.List;

/** Inspect and step the actual simulator without widening the production API for tests. */
final class TrainSimulationTestSupport {
	private TrainSimulationTestSupport() {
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
}
