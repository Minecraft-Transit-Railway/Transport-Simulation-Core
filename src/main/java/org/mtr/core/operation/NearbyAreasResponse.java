package org.mtr.core.operation;

import it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.*;
import org.mtr.core.generated.operation.NearbyAreasResponseSchema;

import java.io.IOException;

public final class NearbyAreasResponse extends NearbyAreasResponseSchema {


	NearbyAreasResponse() {
		super();
	}

	public NearbyAreasResponse(Fields fields) {
		super(fields);
	}

	public NearbyAreasResponse(MessageUnpacker in, Data data) throws IOException {
		super(in, data);
	}

	public ObjectImmutableList<Station> getStations() {
		return new ObjectImmutableList<>(stations);
	}

	public ObjectImmutableList<DepotCommon> getDepots() {
		return new ObjectImmutableList<>(depots);
	}

	void add(AreaBase area) {
		if (area instanceof Station) {
			stations.add((Station) area);
		} else if (area instanceof DepotCommon) {
			depots.add((DepotCommon) area);
		}
	}
}
