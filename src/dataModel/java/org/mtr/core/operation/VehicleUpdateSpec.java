package org.mtr.core.operation;

import org.mtr.core.data.Vehicle;
import org.mtr.core.data.VehicleExtraData;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class VehicleUpdateSpec {

	@Final Vehicle vehicle;

	@Final VehicleExtraData data;
}
