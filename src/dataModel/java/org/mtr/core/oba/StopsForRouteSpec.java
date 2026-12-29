package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class StopsForRouteSpec {

	@Final String routeId;

	ObjectArrayList<String> stopIds;

	ObjectArrayList<StopGrouping> stopGroupings;

	ObjectArrayList<String> polylines;
}
