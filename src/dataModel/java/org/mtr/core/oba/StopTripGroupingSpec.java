package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class StopTripGroupingSpec {

	@Final @Range(min = 0) long directionId;

	@Final String tripHeadsign;

	ObjectArrayList<String> stopIds;

	ObjectArrayList<String> tripIds;

	ObjectArrayList<TripWithStopTimes> tripsWithStopTimes;
}
