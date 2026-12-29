package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.Range;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class ScheduleForStopSpec {

	@Final @Range(min = 0) long date;

	@Final String stopId;

	ObjectArrayList<StopRouteSchedule> stopRouteSchedules;

	@Final String timeZone;

	ObjectArrayList<StopCalendarDay> stopCalendarDays;
}
