package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.ManualDecodeConstruction;
import org.mtr.core.generator.javadsl.Range;

@Generate
@ManualDecodeConstruction
@JavaExtends("org.mtr.core.data.VehicleCommon")
public class VehicleSpec extends VehicleCommonSpec {

	@Range(min = 0) long elapsedDwellTime;

	@Range(min = 0) long nextStoppingIndexAto;

	@Range(min = 0) long nextStoppingIndexManual;

	long sidingDepartureTime = -1;
}
