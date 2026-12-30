package org.mtr.core.operation;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class CarDetailsSpec {

	@Final String vehicleId;

	@Final long capacity;

	@Final long passengerCount;
}
