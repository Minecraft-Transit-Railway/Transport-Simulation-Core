package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class VehicleCarSpec {

	@Final String vehicleId;

	@Final @Range(min = 0) double length;

	@Final @Range(min = 0) double width;

	@Final @Range(min = 1) long capacity;

	@Final double bogie1Position;

	@Final double bogie2Position;

	@Final @Range(min = 0) double couplingPadding1;

	@Final @Range(min = 0) double couplingPadding2;
}
