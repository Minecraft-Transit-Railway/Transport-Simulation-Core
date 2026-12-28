package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class VehicleRidingEntitySpec {

	@Final String clientId;

	@Final long ridingCar;

	@Final double x;

	@Final double y;

	@Final double z;

	@Final boolean isOnGangway;

	@Final boolean isDriver;

	@Final boolean manualAccelerate;

	@Final boolean manualBrake;

	@Final boolean manualToggleDoors;

	@Final boolean manualToggleAto;

	@Final boolean doorOverride;
}
