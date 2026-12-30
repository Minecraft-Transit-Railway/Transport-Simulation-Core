package org.mtr.core.operation;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.tool.Angle;

@Generate
public class LiftCustomizationRequestSpec {

	@Final long id;

	@Final double height;

	@Final double width;

	@Final double depth;

	@Final double offsetX;

	@Final double offsetY;

	@Final double offsetZ;

	@Final boolean isDoubleSided;

	@Final String style;

	@Final Angle angle;
}
