package org.mtr.core.data;

import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.PassengerDirectionSchema;
import org.mtr.core.tool.ConditionalList;

import java.io.IOException;

public final class PassengerDirection extends PassengerDirectionSchema implements ConditionalList {

	public PassengerDirection(long routeId, long startPlatformId, long endPlatformId, long startTime, long endTime) {
		super(routeId, startPlatformId, endPlatformId, startTime, endTime);
	}

	public PassengerDirection(Fields fields) {
		super(fields);
	}

	public PassengerDirection(MessageUnpacker in) throws IOException {
		super(in);
	}

	@Override
	public boolean matchesCondition(double value) {
		return value >= startTime;
	}

	public long getEndTime() {
		return endTime;
	}

	/**
	 * @return planned start time for this leg (used for stale-wait detection).
	 */
	public long getStartTime() {
		return startTime;
	}

	public long getRouteId() {
		return routeId;
	}

	public long getStartPlatformId() {
		return startPlatformId;
	}

	public long getEndPlatformId() {
		return endPlatformId;
	}
}
