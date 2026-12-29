package org.mtr.core.oba;

import org.mtr.core.generated.oba.StopSchema;

public final class Stop extends StopSchema {

	public Stop(String id, String code, String name, double lat, double lon, StopDirection direction) {
		super(id, code, name, "", lat, lon, "", 0, WheelchairBoarding.UNKNOWN, direction);
	}

	public void addRouteId(String routeId) {
		routeIds.add(routeId);
	}
}
