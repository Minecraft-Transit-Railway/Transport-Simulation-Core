package org.mtr.core.operation;

import org.mtr.core.data.Lift;
import org.mtr.core.tool.Angle;

public record LiftCustomizationRequest(
		long id,
		double height,
		double width,
		double depth,
		double offsetX,
		double offsetY,
		double offsetZ,
		boolean isDoubleSided,
		String style,
		Angle angle
) {

	public LiftCustomizationRequest(Lift lift) {
		this(lift.getId(), lift.getHeight(), lift.getWidth(), lift.getDepth(), lift.getOffsetX(), lift.getOffsetY(), lift.getOffsetZ(), lift.getIsDoubleSided(), lift.getStyle(), lift.getAngle());
	}
}
