package org.mtr.core.operation;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.operation.CarDetailsSchema;

import java.io.IOException;

public final class CarDetails extends CarDetailsSchema {

	public CarDetails(String vehicleId, long capacity, long passengerCount) {
		super(vehicleId, capacity, passengerCount);
	}

	public CarDetails(Fields fields) {
		super(fields);
	}

	public CarDetails(MessageUnpacker in) throws IOException {
		super(in);
	}

	public String getVehicleId() {
		return vehicleId;
	}

	public double getCapacity() {
		return capacity;
	}

	public double getPassengerCount() {
		return passengerCount;
	}
}
