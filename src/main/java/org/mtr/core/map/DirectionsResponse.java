package org.mtr.core.map;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generated.map.DirectionsResponseSchema;

public final class DirectionsResponse extends DirectionsResponseSchema {

	public DirectionsResponse(
		long totalRefreshGraphTime,
		long totalRefreshArrivalsTime,
		long totalPathFindingTime,
		long longestRefreshGraphTime,
		long longestRefreshArrivalsTime,
		long longestPathFindingTime
	) {
		super(
			totalRefreshGraphTime,
			totalRefreshArrivalsTime,
			totalPathFindingTime,
			longestRefreshGraphTime,
			longestRefreshArrivalsTime,
			longestPathFindingTime
		);
	}

	public ObjectArrayList<DirectionsConnection> getDirectionsConnections() {
		return connections;
	}
}
