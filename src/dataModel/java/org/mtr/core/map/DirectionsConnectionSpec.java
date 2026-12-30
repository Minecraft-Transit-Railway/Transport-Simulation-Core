package org.mtr.core.map;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class DirectionsConnectionSpec {

	@Final String routeId;

	@Final String startStationId;

	@Final String endStationId;

	@Final String startPlatformName;

	@Final String endPlatformName;

	@Final long startTime;

	@Final long endTime;

	@Final long walkingDistance;
}
