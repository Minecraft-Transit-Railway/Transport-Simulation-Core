package org.mtr.core.data;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.LiftFloorSchema;

import java.io.IOException;

public class LiftFloor extends LiftFloorSchema {

	public LiftFloor(Position position) {
		super(position);
	}

	public LiftFloor(Position position, String number, String description) {
		super(position);
		setNumberAndDescription(number, description);
	}

	public LiftFloor(Fields fields) {
		super(fields);
	}

	public LiftFloor(MessageUnpacker in) throws IOException {
		super(in);
	}

	public Position getPosition() {
		return position;
	}

	public String getNumber() {
		return number;
	}

	public String getDescription() {
		return description;
	}

	public void setNumberAndDescription(String number, String description) {
		this.number = number;
		this.description = description;
	}
}
