package org.mtr.core.oba;

import org.jspecify.annotations.Nullable;
import org.mtr.core.generated.oba.ScheduleSchema;

import java.util.TimeZone;

public final class Schedule extends ScheduleSchema {

	public Schedule(String previousTripId, String nextTripId, @Nullable Frequency frequency) {
		super(TimeZone.getDefault().getID(), previousTripId, nextTripId);
		this.frequency = frequency;
	}

	public void addStopTime(StopTime stopTime) {
		stopTimes.add(stopTime);
	}

}
