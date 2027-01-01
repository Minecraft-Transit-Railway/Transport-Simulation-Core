package org.mtr.core.data;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.SimplifiedRoutePlatformSchema;

import java.io.IOException;

public final class SimplifiedRoutePlatform extends SimplifiedRoutePlatformSchema {

	public SimplifiedRoutePlatform(long platformId, long stationId, String destination, String stationName) {
		super(platformId, stationId, destination, stationName);
	}

	public SimplifiedRoutePlatform(Fields fields) {
		super(fields);
	}

	public SimplifiedRoutePlatform(MessageUnpacker in) throws IOException {
		super(in);
	}

	public long getPlatformId() {
		return platformId;
	}

	public long getStationId() {
		return stationId;
	}

	public String getStationName() {
		return stationName;
	}

	public String getDestination() {
		return destination;
	}
}
