package org.mtr.core.operation;

import org.jspecify.annotations.Nullable;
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

	/** Snapshot permissions on the Minecraft thread. Only depot keys restrict the depot ID. */
	public PlayerUpdate forPlayer(UUID playerId, boolean canDrive, boolean canOpenDoors, @Nullable Long keyDepotId) {
		return new PlayerUpdate(this, playerId, canDrive, canOpenDoors, keyDepotId);
	}

	private VehicleRidingEntity rider(UUID playerId, boolean canDrive, boolean canOpenDoors) {
		final boolean driver = !isDismount() && (canDrive || canOpenDoors);
		return new VehicleRidingEntity(playerId, ridingCar, x, y, z, isOnGangway, driver,
				driver && canDrive && manualAccelerate, driver && canDrive && manualBrake, driver && canOpenDoors && manualToggleDoors,
				driver && canDrive && manualToggleAto, driver && canOpenDoors && doorOverride);
	}

	public record PlayerUpdate(UpdateVehicleRidingEntities request, UUID playerId, boolean canDrive, boolean canOpenDoors, @Nullable Long keyDepotId) {

		public VehicleRidingEntity riderForDepot(@Nullable Long depotId) {
			final boolean matches = keyDepotId == null || keyDepotId.equals(depotId);
			return request.rider(playerId, matches && canDrive, matches && canOpenDoors);
		}

		public void update(Simulator simulator) {
			final Siding siding = simulator.sidingIdMap.get(request.sidingId);
			if (siding != null) {
				final var depot = siding.getArea();
				siding.updateVehicleRidingEntities(request.vehicleId, ObjectArrayList.of(riderForDepot(depot == null ? null : depot.getId())));
			}
		}
	}
}
