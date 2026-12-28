package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class StopTimeSpec {

	@Final String stopId;

	@Final @Range(min = 0) long arrivalTime;

	@Final @Range(min = 0) long departureTime;

	@Final @Range(min = 0) long pickupType;

	@Final @Range(min = 0) long dropOffType;

	@Final String stopHeadsign;
}
