package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class ScheduledStopTimeSpec {

	@Final boolean arrivalEnabled;

	@Final @Range(min = 0) long arrivalTime;

	@Final boolean departureEnabled;

	@Final @Range(min = 0) long departureTime;

	@Final String tripId;
}
