package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.Range;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class ScheduleForRouteSpec {

	@Final String routeId;

	ObjectArrayList<String> serviceIds;

	@Final @Range(min = 0) long scheduleDate;

	ObjectArrayList<StopTripGrouping> stopTripGroupings;
}
