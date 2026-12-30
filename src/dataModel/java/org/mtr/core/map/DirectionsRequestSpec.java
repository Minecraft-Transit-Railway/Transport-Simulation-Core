package org.mtr.core.map;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.ManualDecodeConstruction;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.LOAD)
@ManualDecodeConstruction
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
