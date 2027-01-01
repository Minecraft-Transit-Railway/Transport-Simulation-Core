package org.mtr.core.operation;

import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.Lift;
import org.mtr.core.data.LiftDirection;
import org.mtr.core.data.LiftInstruction;
import org.mtr.core.data.Position;
import org.mtr.core.generated.operation.PressLiftInstructionSchema;

import java.io.IOException;

public final class PressLiftInstruction extends PressLiftInstructionSchema {

	PressLiftInstruction(Position position, LiftDirection direction) {
		super(position, direction);
	}

	public PressLiftInstruction(Fields fields) {
		super(fields);
	}

	public PressLiftInstruction(MessageUnpacker in) throws IOException {
		super(in);
	}

	@Nullable
	LiftInstruction getLiftInstruction(Lift lift) {
		final int floor = lift.getFloorIndex(position);
		return floor >= 0 ? new LiftInstruction(floor, direction) : null;
	}
}
