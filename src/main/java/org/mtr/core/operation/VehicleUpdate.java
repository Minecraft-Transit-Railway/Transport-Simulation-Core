package org.mtr.core.operation;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.VehicleExtraData;
import org.mtr.core.generated.data.VehicleSchema;
import org.mtr.core.generated.operation.VehicleUpdateSchema;

import java.io.IOException;

public final class VehicleUpdate extends VehicleUpdateSchema {

	public VehicleUpdate(VehicleSchema.Fields vehicle, VehicleExtraData data) {
		super(vehicle, data);
	}

	public VehicleUpdate(Fields fields) {
		super(fields);
	}

	public VehicleUpdate(MessageUnpacker in) throws IOException {
		super(in);
	}

	public VehicleSchema.Fields getVehicleFields() {
		return vehicle;
	}

	public VehicleExtraData getVehicleExtraData() {
		return data;
	}
}
