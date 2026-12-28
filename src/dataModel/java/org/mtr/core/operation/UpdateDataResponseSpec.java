package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.Depot;
import org.mtr.core.data.Home;
import org.mtr.core.data.Landmark;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Rail;
import org.mtr.core.data.Route;
import org.mtr.core.data.Siding;
import org.mtr.core.data.SimplifiedRoute;
import org.mtr.core.data.Station;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class UpdateDataResponseSpec {

	ObjectArrayList<Station> stations;

	ObjectArrayList<Platform> platforms;

	ObjectArrayList<Siding> sidings;

	ObjectArrayList<Route> routes;

	ObjectArrayList<SimplifiedRoute> simplifiedRoutes;

	ObjectArrayList<Depot> depots;

	ObjectArrayList<Rail> rails;

	ObjectArrayList<Home> homes;

	ObjectArrayList<Landmark> landmarks;
}
