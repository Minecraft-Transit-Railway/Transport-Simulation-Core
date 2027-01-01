package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class ArrivalAndDepartureSpec {

	@Final String routeId;

	@Final String tripId;

	@Final @Range(min = 0) long serviceDate;

	@Final String stopId;

	@Final @Range(min = 0) long stopSequence;

	@Final @Range(min = 0) long totalStopsInTrip;

	@Final @Range(min = 0) long blockTripSequence;

	@Final String routeShortName;

	@Final String routeLongName;

	@Final String tripHeadsign;

	@Final boolean arrivalEnabled;

	@Final boolean departureEnabled;

	@Final @Range(min = 0) long scheduledArrivalTime;

	@Final @Range(min = 0) long scheduledDepartureTime;

	Frequency frequency;

	@Final boolean predicted;

	@Final @Range(min = 0) long predictedArrivalTime;

	@Final @Range(min = 0) long predictedDepartureTime;

	@Final double distanceFromStop;

	@Final OccupancyStatus historicalOccupancy;

	@Final long numberOfStopsAway;

	@Final OccupancyStatus occupancyStatus;

	ObjectArrayList<String> situationIds;

	@Final String status;

	TripStatus tripStatus;

	@Final String vehicleId;
}
