package org.mtr.core.operation;

import org.mtr.core.data.Vehicle;
import org.mtr.core.data.VehicleExtraData;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.UseFields;

@Generate
public class VehicleUpdateSpec {

	@Final @UseFields Vehicle vehicle;

	@Final VehicleExtraData data;
}
