package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class VehicleExtraDataSpec {

	@Final long depotId;

	@Final long sidingId;

	long previousRouteId;

	long previousPlatformId;

	long previousStationId;

	long previousRouteColor;

	String previousRouteName;

	String previousRouteNumber;

	RouteType previousRouteType;

	Route.CircularState previousRouteCircularState;

	String previousStationName;

	String previousRouteDestination;

	long thisRouteId;

	long thisPlatformId;

	long thisStationId;

	long thisRouteColor;

	String thisRouteName;

	String thisRouteNumber;

	RouteType thisRouteType;

	Route.CircularState thisRouteCircularState;

	String thisStationName;

	String thisRouteDestination;

	long nextRouteId;

	long nextPlatformId;

	long nextStationId;

	long nextRouteColor;

	String nextRouteName;

	String nextRouteNumber;

	RouteType nextRouteType;

	Route.CircularState nextRouteCircularState;

	String nextStationName;

	String nextRouteDestination;

	boolean isTerminating;

	ObjectArrayList<InterchangeColorsForStationName> interchangeColorsForStationNameList;

	double stoppingPoint;

	long powerLevel;

	double speedTarget;

	boolean doorTarget;

	boolean isCurrentlyManual;

	@Final @Range(min = 0) double railLength;

	@Final @Range(min = 0) double totalVehicleLength;

	@Final @Range(min = 0) long repeatIndex1;

	@Final @Range(min = 0) long repeatIndex2;

	@Final @Range(min = 0) double acceleration;

	@Final @Range(min = 0) double deceleration;

	@Final boolean isManualAllowed;

	@Final @Range(min = 0) double maxManualSpeed;

	@Final @Range(min = 0) long manualToAutomaticTime;

	@Final @Range(min = 0) double totalDistance;

	@Final @Range(min = 0) double defaultPosition;

	ObjectArrayList<VehicleCar> vehicleCars;

	ObjectArrayList<PathData> path;

	ObjectArrayList<VehicleRidingEntity> ridingEntities;
}
