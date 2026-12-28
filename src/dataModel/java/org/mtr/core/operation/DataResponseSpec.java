package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Depot;
import org.mtr.core.data.Home;
import org.mtr.core.data.Landmark;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Rail;
import org.mtr.core.data.Siding;
import org.mtr.core.data.SimplifiedRoute;
import org.mtr.core.data.Station;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class DataResponseSpec {

	ObjectArrayList<Station> stations;

	LongArrayList stationsToKeep;

	ObjectArrayList<Platform> platforms;

	LongArrayList platformsToKeep;

	ObjectArrayList<Siding> sidings;

	LongArrayList sidingsToKeep;

	ObjectArrayList<SimplifiedRoute> simplifiedRoutes;

	LongArrayList simplifiedRoutesToKeep;

	ObjectArrayList<Depot> depots;

	LongArrayList depotsToKeep;

	ObjectArrayList<Rail> rails;

	ObjectArrayList<String> railsToKeep;

	ObjectArrayList<Home> homes;

	LongArrayList homesToKeep;

	ObjectArrayList<Landmark> landmarks;

	LongArrayList landmarksToKeep;
}
