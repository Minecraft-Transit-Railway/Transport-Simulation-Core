package org.mtr.core.map;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class ClientSpec {

	@Final String id;

	@Final String name;

	@Final long x;

	@Final long z;

	@Final String stationId;

	@Final String routeId;

	@Final String routeStationId1;

	@Final String routeStationId2;
}
