package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;
import org.mtr.core.tool.Angle;

@Generate
public class PathDataSpec {

	@Final long savedRailBaseId;

	@Final @Range(min = 1) long dwellTime;

	@Final long stopIndex;

	@Final double startDistance;

	@Final double endDistance;

	@Final Position startPosition;

	@Final Angle startAngle;

	@Final Position endPosition;

	@Final Angle endAngle;

	long speedLimit;
}
