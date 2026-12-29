package org.mtr.core.data;

import org.mtr.core.generator.javadsl.ConstructorContext;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.Range;

@Generate
@JavaExtends("org.mtr.core.data.NameColorDataBase")
public abstract class VehicleCommonSpec extends NameColorDataBaseSpec {

	@Range(min = 0) double speed;

	@Range(min = 0) double railProgress;

	boolean reversed;

	long departureIndex = -1;

	@ConstructorContext VehicleExtraData vehicleExtraData;
}
