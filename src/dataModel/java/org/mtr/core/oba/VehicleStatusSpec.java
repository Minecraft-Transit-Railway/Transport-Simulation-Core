package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.Range;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class VehicleStatusSpec {

	@Final String vehicleId;

	@Final @Range(min = 0) long lastUpdateTime;

	@Final @Range(min = 0) long lastLocationUpdateTime;

	@Final Position location;

	@Final String tripId;

	@Final TripStatus tripStatus;
}
