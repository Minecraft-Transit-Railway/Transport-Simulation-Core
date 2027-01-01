package org.mtr.core.operation;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class UpdateVehicleRidingEntitiesSpec {

	@Final long sidingId;

	@Final long vehicleId;

	@Final long ridingCar;

	@Final double x;

	@Final double y;

	@Final double z;

	@Final boolean isOnGangway;

	@Final boolean manualAccelerate;

	@Final boolean manualBrake;

	@Final boolean manualToggleDoors;

	@Final boolean manualToggleAto;

	@Final boolean doorOverride;
}
