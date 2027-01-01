package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class InterchangeColorsForStationNameSpec {

	@Final String stationName;

	ObjectArrayList<InterchangeRouteNamesForColor> interchangeRouteNamesForColorList;
}
