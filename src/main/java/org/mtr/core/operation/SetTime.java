package org.mtr.core.operation;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.operation.SetTimeSchema;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;

public final class SetTime extends SetTimeSchema {

	public SetTime(long gameMillis, long millisPerDay, boolean isTimeMoving) {
		super(gameMillis, millisPerDay, isTimeMoving);
	}

	public SetTime(Fields fields) {
		super(fields);
	}

	public SetTime(MessageUnpacker in) throws IOException {
		super(in);
	}

	public void setGameTime(Simulator simulator) {
		simulator.setGameTime(gameMillis, millisPerDay, isTimeMoving);
	}
}
