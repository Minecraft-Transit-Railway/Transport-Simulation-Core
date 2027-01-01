package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.DepotCommon;
import org.mtr.core.data.Station;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class NearbyAreasResponseSpec {

	ObjectArrayList<DepotCommon> depots;

	ObjectArrayList<Station> stations;
}
