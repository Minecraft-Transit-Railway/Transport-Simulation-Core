package org.mtr.core.map;

import org.mtr.core.data.Platform;
import org.mtr.core.data.Position;
import org.mtr.core.generated.map.RouteStationSchema;

public final class RouteStation extends RouteStationSchema {

	private RouteStation(String id, Position position, String name, long dwellTime) {
		super(id, position.getX(), position.getY(), position.getZ(), name, dwellTime);
	}

	static RouteStation create(Platform platform) {
		final Position position = platform.getMidPosition();
		return new RouteStation(platform.area.getHexId(), position, platform.getName(), platform.getDwellTime());
	}
}
