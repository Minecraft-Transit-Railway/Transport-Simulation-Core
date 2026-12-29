package org.mtr.core.operation;

import org.mtr.core.data.Lift;
import org.mtr.core.data.LiftFloor;
import org.mtr.core.simulation.Simulator;

import java.util.List;

/** Server-local floor scan. Customization defaults apply only when no existing lift overlaps. */
public record GenerateByLiftRequest(LiftCustomizationRequest defaults, List<LiftFloor> floors) {

	public GenerateByLiftRequest {
		floors = List.copyOf(floors);
	}

	public GenerateByLiftRequest(Lift lift) {
		this(new LiftCustomizationRequest(lift), new Lift.Fields(lift).floors);
	}

	public void generate(Simulator simulator) {
		if (floors.isEmpty()) {
			return;
		}
		Lift lift = null;
		for (final var iterator = simulator.lifts.iterator(); iterator.hasNext(); ) {
			final Lift existing = iterator.next();
			if (existing.overlappingFloors(floors)) {
				if (lift == null) {
					lift = existing;
				}
				iterator.remove();
			}
		}
		if (lift == null) {
			final Lift.Fields fields = new Lift.Fields();
			fields.id = defaults.id();
			lift = new Lift(fields, simulator);
			lift.applyCustomization(defaults);
		}
		lift.setFloors(floors);
		simulator.lifts.add(lift);
		simulator.sync();
	}
}
