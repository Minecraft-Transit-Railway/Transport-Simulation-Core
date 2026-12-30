package org.mtr.core.map;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class RouteStationSpec {

	@Final String id;

	@Final long x;

	@Final long y;

	@Final long z;

	@Final String name;

	@Final long dwellTime;
}
