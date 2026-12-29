package org.mtr.core.operation;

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
}
