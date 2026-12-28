package org.mtr.core.map;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class DirectionsRequestSpec {

	long startPositionX;

	long startPositionY;

	long startPositionZ;

	String startStationName;

	String startClientId;

	long endPositionX;

	long endPositionY;

	long endPositionZ;

	String endStationName;

	String endClientId;

	@Final long startTime;
}
