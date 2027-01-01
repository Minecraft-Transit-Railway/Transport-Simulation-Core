package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.Lift;
import org.mtr.core.data.NameColorDataBase;
import org.mtr.core.data.Passenger;
import org.mtr.core.data.Rail;
import org.mtr.core.data.VehicleCommon;
import org.mtr.core.generated.operation.DynamicDataResponseSchema;

import java.io.IOException;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToLongFunction;

public final class DynamicDataResponse extends DynamicDataResponseSchema {

	public final UUID uuid;

	public DynamicDataResponse(UUID uuid) {
		super(uuid.toString());
		this.uuid = uuid;
	}

	public DynamicDataResponse(Fields fields) {
		super(fields);
		uuid = UUID.fromString(clientId);
	}

	public DynamicDataResponse(MessageUnpacker in) throws IOException {
		super(in);
		uuid = UUID.fromString(clientId);
	}

	/** Construct each replacement once. Vehicle render state survives a replacement with the same ID. */
	public <T extends VehicleCommon> boolean applyVehicles(ObjectArraySet<T> vehicles, Function<VehicleUpdate, T> create, Consumer<T> dispose) {
		return reconcile(vehicles, vehiclesToKeep, vehiclesToUpdate, update -> update.getVehicleFields().id, create, dispose);
	}

	public boolean applyLifts(ObjectArraySet<Lift> lifts, Function<Lift.Fields, Lift> create) {
		return reconcile(lifts, liftsToKeep, liftsToUpdate, fields -> fields.id, create, null);
	}

	public boolean applyPassengers(ObjectArraySet<Passenger> passengers, Function<Passenger.Fields, Passenger> create) {
		return reconcile(passengers, passengersToKeep, passengersToUpdate, fields -> fields.id, create, null);
	}

	private static <T extends NameColorDataBase, U> boolean reconcile(
			ObjectArraySet<T> current, LongArrayList keep, ObjectArrayList<U> updates,
			ToLongFunction<U> id, Function<U, T> create, @Nullable Consumer<T> dispose
	) {
		final LongOpenHashSet retained = new LongOpenHashSet(keep);
		final Long2ObjectLinkedOpenHashMap<U> replacements = new Long2ObjectLinkedOpenHashMap<>();
		for (final U update : updates) {
			replacements.put(id.applyAsLong(update), update);
		}
		final boolean removed = current.removeIf(item -> {
			if (replacements.containsKey(item.getId())) {
				return true;
			}
			if (retained.contains(item.getId())) {
				return false;
			}
			if (dispose != null) {
				dispose.accept(item);
			}
			return true;
		});
		replacements.values().forEach(update -> current.add(create.apply(update)));
		return removed || !replacements.isEmpty();
	}

	public void iterateSignalBlockUpdates(Consumer<SignalBlockUpdate> consumer) {
		signalBlockUpdates.forEach(consumer);
	}

	public void addVehicleToUpdate(VehicleUpdate vehicleUpdate) {
		vehiclesToUpdate.add(vehicleUpdate);
	}

	public void addVehicleToKeep(long vehicleId) {
		vehiclesToKeep.add(vehicleId);
	}

	public void addLiftToUpdate(Lift.Fields fields) {
		liftsToUpdate.add(fields);
	}

	public void addLiftToKeep(long liftId) {
		liftsToKeep.add(liftId);
	}

	public void addPassengerToUpdate(Passenger.Fields fields) {
		passengersToUpdate.add(fields);
	}

	public void addPassengerToKeep(long passengerId) {
		passengersToKeep.add(passengerId);
	}

	public void addSignalBlockUpdate(Rail rail) {
		signalBlockUpdates.add(new SignalBlockUpdate(rail));
	}
}
