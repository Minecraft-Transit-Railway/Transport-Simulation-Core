package org.mtr.core.operation;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.ClientData;
import org.mtr.core.data.Data;
import org.mtr.core.generated.operation.ListDataResponseSchema;
import org.mtr.core.simulation.Simulator;

import java.io.IOException;

public final class ListDataResponse extends ListDataResponseSchema {

	private final Data data;

	public ListDataResponse(Data data) {
		this.data = data;
	}

	public ListDataResponse(Fields fields, Data data) {
		super(fields);
		this.data = data;
	}

	public ListDataResponse(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
		this.data = data;
	}

	public ListDataResponse list() {
		if (!(this.data instanceof final Simulator data)) {
			throw new IllegalStateException("Only the simulator can list all entities");
		}
		stations.addAll(data.stations);
		platforms.addAll(data.platforms);
		sidings.addAll(data.sidings);
		routes.addAll(data.routes);
		depots.addAll(data.depots);
		homes.addAll(data.homes);
		landmarks.addAll(data.landmarks);
		return this;
	}

	public void write() {
		if (!(this.data instanceof final ClientData data)) {
			throw new IllegalStateException("Apply decoded entities to client data only");
		}
		data.stations.clear();
		data.stations.addAll(stations);
		data.platforms.clear();
		data.platforms.addAll(platforms);
		data.sidings.clear();
		data.sidings.addAll(sidings);
		data.routes.clear();
		data.routes.addAll(routes);
		data.depots.clear();
		data.depots.addAll(depots);
		data.homes.clear();
		data.homes.addAll(homes);
		data.landmarks.clear();
		data.landmarks.addAll(landmarks);
		data.sync();
	}
}
