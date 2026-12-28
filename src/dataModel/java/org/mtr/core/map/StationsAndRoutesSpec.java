package org.mtr.core.map;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class StationsAndRoutesSpec {

	ObjectArrayList<Station> stations;

	ObjectArrayList<Route> routes;

	ObjectArrayList<String> dimensions;
}
