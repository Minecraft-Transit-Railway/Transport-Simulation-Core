package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Position;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class DeleteDataResponseSpec {

	LongArrayList stationIds;

	LongArrayList platformIds;

	LongArrayList sidingIds;

	LongArrayList routeIds;

	LongArrayList depotIds;

	LongArrayList liftIds;

	ObjectArrayList<String> railIds;

	ObjectArrayList<Position> railNodePositions;

	LongArrayList homeIds;

	LongArrayList landmarkIds;
}
