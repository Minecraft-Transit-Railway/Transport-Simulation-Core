package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.DepotCommon;
import org.mtr.core.data.HomeCommon;
import org.mtr.core.data.LandmarkCommon;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Route;
import org.mtr.core.data.SidingCommon;
import org.mtr.core.data.Station;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class ListDataResponseSpec {

	ObjectArrayList<Station> stations;

	ObjectArrayList<Platform> platforms;

	ObjectArrayList<SidingCommon> sidings;

	ObjectArrayList<Route> routes;

	ObjectArrayList<DepotCommon> depots;

	ObjectArrayList<HomeCommon> homes;

	ObjectArrayList<LandmarkCommon> landmarks;
}
