package org.mtr.core.data;

public record LiftFloor(Position position, String number, String description) {

	public static final LiftFloor DEFAULT = new LiftFloor(Position.ZERO);

	public LiftFloor(Position position) {
		this(position, "", "");
	}
}
