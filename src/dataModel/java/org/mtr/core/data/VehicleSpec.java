package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.ManualDecodeConstruction;
import org.mtr.core.generator.javadsl.Range;

@Generate
@ManualDecodeConstruction
@JavaExtends("org.mtr.core.data.NameColorDataBase")
public class VehicleSpec extends NameColorDataBaseSpec {

	@Range(min = 0) double speed;

	@Range(min = 0) double railProgress;

	@Range(min = 0) long elapsedDwellTime;

	@Range(min = 0) long nextStoppingIndexAto;

	@Range(min = 0) long nextStoppingIndexManual;

	boolean reversed;

	long departureIndex = -1;

	long sidingDepartureTime = -1;
}
