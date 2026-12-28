package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class TripStatusSpec {

	@Final String activeTripId;

	@Final @Range(min = 0) long blockTripSequence;

	@Final @Range(min = 0) long serviceDate;

	Frequency frequency;

	@Final @Range(min = 0) double scheduledDistanceAlongTrip;

	@Final @Range(min = 0) double totalDistanceAlongTrip;

	@Final Position position;

	@Final double orientation;

	@Final String closestStop;

	@Final long closestStopTimeOffset;

	@Final String nextStop;

	@Final long nextStopTimeOffset;

	@Final OccupancyStatus occupancyStatus;

	@Final String phase;

	@Final String status;

	@Final boolean predicted;

	@Final @Range(min = 0) long lastUpdateTime;

	@Final @Range(min = 0) long lastLocationUpdateTime;

	@Final Position lastKnownLocation;

	@Final @Range(min = 0) double lastKnownDistanceAlongTrip;

	@Final double lastKnownOrientation;

	@Final @Range(min = 0) double distanceAlongTrip;

	@Final long scheduleDeviation;

	@Final String vehicleId;

	ObjectArrayList<String> situationIds;
}
