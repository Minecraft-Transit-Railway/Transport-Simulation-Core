package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class ScheduleStopTimeSpec {

	@Final @Range(min = 0) long arrivalTime;

	@Final @Range(min = 0) long departureTime;

	@Final String serviceId;

	@Final String tripId;
}
