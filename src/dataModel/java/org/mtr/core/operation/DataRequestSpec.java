package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Position;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class DataRequestSpec {

	@Final String clientId;

	@Final Position clientPosition;

	@Final long requestRadius;

	LongArrayList existingStationIds;

	LongArrayList existingPlatformIds;

	LongArrayList existingSidingIds;

	LongArrayList existingSimplifiedRouteIds;

	LongArrayList existingDepotIds;

	ObjectArrayList<String> existingRailIds;

	LongArrayList existingHomeIds;

	LongArrayList existingLandmarkIds;
}
