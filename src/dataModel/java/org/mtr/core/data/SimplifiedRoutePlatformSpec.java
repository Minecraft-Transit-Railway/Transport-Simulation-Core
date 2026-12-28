package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@JavaExtends("org.mtr.core.data.InterchangeColorsForStationName")
public class SimplifiedRoutePlatformSpec extends InterchangeColorsForStationNameSpec {

	@Final long platformId;

	@Final long stationId;

	@Final String destination;
}
