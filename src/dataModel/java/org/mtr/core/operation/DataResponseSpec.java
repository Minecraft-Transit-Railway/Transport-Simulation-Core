package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.DepotCommon;
import org.mtr.core.data.HomeCommon;
import org.mtr.core.data.LandmarkCommon;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Rail;
import org.mtr.core.data.SidingCommon;
import org.mtr.core.data.SimplifiedRoute;
import org.mtr.core.data.Station;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class DataResponseSpec {

	ObjectArrayList<Station> stations;

	LongArrayList stationsToKeep;

	ObjectArrayList<Platform> platforms;

	LongArrayList platformsToKeep;

	ObjectArrayList<SidingCommon> sidings;

	LongArrayList sidingsToKeep;

	ObjectArrayList<SimplifiedRoute> simplifiedRoutes;

	LongArrayList simplifiedRoutesToKeep;

	ObjectArrayList<DepotCommon> depots;

	LongArrayList depotsToKeep;

	ObjectArrayList<Rail> rails;

	ObjectArrayList<String> railsToKeep;

	ObjectArrayList<HomeCommon> homes;

	LongArrayList homesToKeep;

	ObjectArrayList<LandmarkCommon> landmarks;

	LongArrayList landmarksToKeep;
}
