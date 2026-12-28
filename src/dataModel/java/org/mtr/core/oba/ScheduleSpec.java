package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class ScheduleSpec {

	@Final String timeZone;

	ObjectArrayList<StopTime> stopTimes;

	@Final String previousTripId;

	@Final String nextTripId;

	Frequency frequency;
}
