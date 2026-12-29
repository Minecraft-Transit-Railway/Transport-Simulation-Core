package org.mtr.core.map;

import org.mtr.core.generated.map.ClientSchema;

public final class Client extends ClientSchema {

	public Client(String id, String name, long x, long z, String stationId) {
		super(id, name, x, z, stationId, "", "", "");
	}

	public Client(Client client, String routeId, String routeStationId1, String routeStationId2) {
		super(client.id, client.name, client.x, client.z, client.stationId, routeId, routeStationId1, routeStationId2);
	}
}
