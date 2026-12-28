package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.data.VehicleRidingEntity;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class UpdateVehicleRidingEntitiesSpec {

	@Final long sidingId;

	@Final long vehicleId;

	ObjectArrayList<VehicleRidingEntity> ridingEntities;
}
