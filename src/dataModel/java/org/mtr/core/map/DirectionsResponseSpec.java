package org.mtr.core.map;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class DirectionsResponseSpec {

	ObjectArrayList<DirectionsConnection> connections;

	@Final long totalRefreshGraphTime;

	@Final long totalRefreshArrivalsTime;

	@Final long totalPathFindingTime;

	@Final long longestRefreshGraphTime;

	@Final long longestRefreshArrivalsTime;

	@Final long longestPathFindingTime;
}
