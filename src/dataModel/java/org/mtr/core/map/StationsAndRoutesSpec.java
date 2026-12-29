package org.mtr.core.map;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.JavaClass;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
@JavaClass(StationAndRoutes.class)
public class StationsAndRoutesSpec {

	ObjectArrayList<Station> stations;

	ObjectArrayList<Route> routes;

	ObjectArrayList<String> dimensions;
}
