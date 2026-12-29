package org.mtr.core.operation;

import org.mtr.core.data.VehicleCommon;
import org.mtr.core.data.VehicleExtraData;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.UseFields;

@Generate
public class VehicleUpdateSpec {

	@Final @UseFields VehicleCommon vehicle;

	@Final VehicleExtraData data;
}
