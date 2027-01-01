package org.mtr.core.simulation;

import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Position;
import org.mtr.core.data.VehiclePosition;

/** Access to a single simulation step without the wall clock scheduler. */
public final class SimulatorTestSupport {
	private SimulatorTestSupport() {
	}

	public static void step(Simulator simulator, long millis) {
		if (millis < 0) throw new IllegalArgumentException("A simulation step cannot go backwards");
		final long expected = Math.addExact(simulator.getCurrentMillis(), millis);
		simulator.step(millis);
		if (simulator.getCurrentMillis() != expected) throw new AssertionError("Unexpected simulation time");
	}

	public static ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> trainPositionFrames(Simulator simulator) {
		return simulator.trainPositionFrames();
	}
}
