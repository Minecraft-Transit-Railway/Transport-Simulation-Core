package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.Siding;
import org.mtr.core.data.VehicleRidingEntity;
import org.mtr.core.generated.operation.UpdateVehicleRidingEntitiesSchema;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;
import java.util.UUID;

/** One player per inbound packet. Only the server can bind a rider and driver key. */
public final class UpdateVehicleRidingEntities extends UpdateVehicleRidingEntitiesSchema {

	public UpdateVehicleRidingEntities(long sidingId, long vehicleId, long ridingCar, double x, double y, double z, boolean isOnGangway,
			boolean manualAccelerate, boolean manualBrake, boolean manualToggleDoors, boolean manualToggleAto, boolean doorOverride) {
		super(sidingId, vehicleId, ridingCar, x, y, z, isOnGangway, manualAccelerate, manualBrake, manualToggleDoors, manualToggleAto, doorOverride);
	}

	public UpdateVehicleRidingEntities(Fields fields) {
		super(fields);
	}

	public UpdateVehicleRidingEntities(MessageUnpacker in) throws IOException {
		super(in);
	}

	public boolean isDismount() {
		return ridingCar < 0;
	}

	public PlayerUpdate forPlayer(UUID playerId, boolean canDrive, boolean canOpenDoors) {
		final boolean driver = !isDismount() && (canDrive || canOpenDoors);
		final VehicleRidingEntity rider = new VehicleRidingEntity(playerId, ridingCar, x, y, z, isOnGangway, driver,
				driver && canDrive && manualAccelerate, driver && canDrive && manualBrake, driver && canOpenDoors && manualToggleDoors,
				driver && canDrive && manualToggleAto, driver && canOpenDoors && doorOverride);
		return new PlayerUpdate(sidingId, vehicleId, rider);
	}

	public record PlayerUpdate(long sidingId, long vehicleId, VehicleRidingEntity rider) {

		public void update(Simulator simulator) {
			final Siding siding = simulator.sidingIdMap.get(sidingId);
			if (siding != null) {
				siding.updateVehicleRidingEntities(vehicleId, ObjectArrayList.of(rider));
			}
		}
	}
}
