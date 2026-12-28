package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.Range;

@Generate
@JavaExtends("org.mtr.core.data.SavedRailBase<org.mtr.core.data.Siding, org.mtr.core.data.Depot>")
public class SidingSpec extends SavedRailBaseSpec {

	@Final @Range(min = 0) double railLength;

	ObjectArrayList<VehicleCar> vehicleCars;

	long maxVehicles;

	long delayedVehicleSpeedIncreasePercentage = 25;

	long delayedVehicleReduceDwellTimePercentage = 100;

	boolean earlyVehicleIncreaseDwellTime = true;

	double maxManualSpeed;

	long manualToAutomaticTime = 10000;

	@Range(min = 0) double acceleration = 4e-06;

	@Range(min = 0) double deceleration = 4e-06;
}
