package org.mtr.core.map;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class DeparturesByRouteSpec {

	@Final String id;

	ObjectArrayList<DeparturesByDeviation> departures;
}
