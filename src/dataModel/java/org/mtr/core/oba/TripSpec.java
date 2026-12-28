package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class TripSpec {

	@Final String routeId;

	@Final String serviceId;

	@Final String id;

	@Final String tripHeadsign;

	@Final String tripShortName;

	@Final @Range(min = 0) long directionId;

	@Final String blockId;

	@Final String shapeId;

	@Final String routeShortName;

	@Final String timeZone;
}
