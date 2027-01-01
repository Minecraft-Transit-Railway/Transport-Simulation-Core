package org.mtr.core.data;

import it.unimi.dsi.fastutil.booleans.BooleanBooleanImmutablePair;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.generated.data.VehicleExtraDataSchema;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class VehicleExtraData extends VehicleExtraDataSchema {

	@Getter
	private int stopIndex = -1;
	private double oldStoppingPoint;
	private boolean oldDoorTarget;
	private long oldPowerLevel;
	private double oldSpeedTarget;
	private boolean oldIsCurrentlyManual;
	private boolean hasRidingEntityUpdate;

	public final ObjectImmutableList<PathData> immutablePath;
	public final ObjectImmutableList<VehicleCar> immutableVehicleCars;

	private VehicleExtraData(long depotId, long sidingId, double railLength, double totalVehicleLength, long repeatIndex1, long repeatIndex2, double acceleration, double deceleration, boolean isManualAllowed, double maxManualSpeed, long manualToAutomaticTime, double totalDistance, double defaultPosition, ObjectArrayList<VehicleCar> vehicleCars, ObjectImmutableList<PathData> path) {
		super(depotId, sidingId, railLength, totalVehicleLength, repeatIndex1, repeatIndex2, acceleration, deceleration, isManualAllowed, maxManualSpeed, manualToAutomaticTime, totalDistance, defaultPosition);
		this.path.clear();
		this.path.addAll(path);
		immutablePath = path;
		this.vehicleCars.clear();
		this.vehicleCars.addAll(vehicleCars);
		immutableVehicleCars = new ObjectImmutableList<>(vehicleCars);
	}

	public VehicleExtraData(Fields fields) {
		super(fields);
		immutablePath = new ObjectImmutableList<>(path);
		immutableVehicleCars = new ObjectImmutableList<>(vehicleCars);
	}

	public VehicleExtraData(MessageUnpacker in) throws IOException {
		super(in);
		immutablePath = new ObjectImmutableList<>(path);
		immutableVehicleCars = new ObjectImmutableList<>(vehicleCars);
	}

	private Fields copyWithoutPath() {
		final Fields copy = new Fields(this);
		// Isolate list membership. PathData (including its speed cache) and interchange entries
		// are still shared with the simulator until the update has been encoded.
		copy.path = new ObjectArrayList<>();
		copy.vehicleCars = new ObjectArrayList<>(vehicleCars);
		copy.ridingEntities = new ObjectArrayList<>(ridingEntities);
		copy.interchangeColorsForStationNameList = new ObjectArrayList<>(interchangeColorsForStationNameList);
		return copy;
	}

	VehicleExtraData copyRepeatingTrainPath(int firstIndex, boolean tailOnPreviousLap) {
		final Fields copy = copyWithoutPath();
		final int end = getRepeatIndex2();
		if (tailOnPreviousLap) {
			final double lap = totalDistance - path.get(getRepeatIndex1()).getStartDistance();
			for (int i = firstIndex; i < end; i++) {
				final PathData section = path.get(i);
				copy.path.add(new PathData(section, section.getStartDistance() - lap, section.getEndDistance() - lap));
			}
		}
		// The backwards scan can finish immediately before the first rail of this lap.
		final int start = tailOnPreviousLap || firstIndex == end ? getRepeatIndex1() : firstIndex;
		for (int i = start; i < end; i++) {
			final PathData section = path.get(i);
			if (i > start && section.getStartDistance() > stoppingPoint) break;
			copy.path.add(section);
		}
		return new VehicleExtraData(copy);
	}

	public VehicleExtraData copy(int pathUpdateIndex) {
		final Fields copy = copyWithoutPath();

		for (int i = pathUpdateIndex; i <= path.size(); i++) {
			if (i == path.size()) {
				if (!path.isEmpty()) {
					copy.path.add(0, path.getFirst());
				}
			} else {
				final PathData pathData = path.get(i);
				if (i == pathUpdateIndex || pathData.getStartDistance() <= stoppingPoint) {
					copy.path.add(pathData);
				} else {
					break;
				}
			}
		}

		return new VehicleExtraData(copy);
	}

	public long getDepotId() {
		return depotId;
	}

	public long getSidingId() {
		return sidingId;
	}

	public long getPreviousRouteId() {
		return previousRouteId;
	}

	public long getPreviousPlatformId() {
		return previousPlatformId;
	}

	public long getPreviousStationId() {
		return previousStationId;
	}

	public int getPreviousRouteColor() {
		return (int) (previousRouteColor & 0xFFFFFF);
	}

	public String getPreviousRouteName() {
		return previousRouteName;
	}

	public String getPreviousRouteNumber() {
		return previousRouteNumber;
	}

	public RouteType getPreviousRouteType() {
		return previousRouteType;
	}

	public Route.CircularState getPreviousRouteCircularState() {
		return previousRouteCircularState;
	}

	public String getPreviousStationName() {
		return previousStationName;
	}

	public String getPreviousRouteDestination() {
		return previousRouteDestination;
	}

	public long getThisRouteId() {
		return thisRouteId;
	}

	public long getThisPlatformId() {
		return thisPlatformId;
	}

	public long getThisStationId() {
		return thisStationId;
	}

	public int getThisRouteColor() {
		return (int) (thisRouteColor & 0xFFFFFF);
	}

	public String getThisRouteName() {
		return thisRouteName;
	}

	public String getThisRouteNumber() {
		return thisRouteNumber;
	}

	public RouteType getThisRouteType() {
		return thisRouteType;
	}

	public Route.CircularState getThisRouteCircularState() {
		return thisRouteCircularState;
	}

	public String getThisStationName() {
		return thisStationName;
	}

	public String getThisRouteDestination() {
		return thisRouteDestination;
	}

	public long getNextRouteId() {
		return nextRouteId;
	}

	public long getNextPlatformId() {
		return nextPlatformId;
	}

	public long getNextStationId() {
		return nextStationId;
	}

	public int getNextRouteColor() {
		return (int) (nextRouteColor & 0xFFFFFF);
	}

	public String getNextRouteName() {
		return nextRouteName;
	}

	public String getNextRouteNumber() {
		return nextRouteNumber;
	}

	public RouteType getNextRouteType() {
		return nextRouteType;
	}

	public Route.CircularState getNextRouteCircularState() {
		return nextRouteCircularState;
	}

	public String getNextStationName() {
		return nextStationName;
	}

	public String getNextRouteDestination() {
		return nextRouteDestination;
	}

	public boolean getIsTerminating() {
		return isTerminating;
	}

	public double getAcceleration() {
		return acceleration;
	}

	public double getDeceleration() {
		return deceleration;
	}

	public void iterateInterchanges(BiConsumer<String, InterchangeColorsForStationName> consumer) {
		interchangeColorsForStationNameList.forEach(interchangeColorsForStationName -> consumer.accept(interchangeColorsForStationName.getStationName(), interchangeColorsForStationName));
	}

	public void iterateRidingEntities(Consumer<VehicleRidingEntity> consumer) {
		ridingEntities.forEach(consumer);
	}

	public int getDoorMultiplier() {
		return doorTarget ? 1 : -1;
	}

	public double getStoppingPoint() {
		return stoppingPoint;
	}

	public int getPowerLevel() {
		return (int) powerLevel;
	}

	public double getSpeedTarget() {
		return speedTarget;
	}

	public boolean getIsCurrentlyManual() {
		return isCurrentlyManual;
	}

	public double getTotalVehicleLength() {
		return totalVehicleLength;
	}

	public double getMaxManualSpeed() {
		return maxManualSpeed;
	}

	public boolean getIsManualAllowed() {
		return isManualAllowed;
	}

	protected double getRailLength() {
		return railLength;
	}

	protected int getRepeatIndex1() {
		return (int) repeatIndex1;
	}

	protected int getRepeatIndex2() {
		return (int) repeatIndex2;
	}

	protected long getManualToAutomaticTime() {
		return manualToAutomaticTime;
	}

	protected double getTotalDistance() {
		return totalDistance;
	}

	protected double getDefaultPosition() {
		return defaultPosition;
	}

	protected void setStoppingPoint(double stoppingPoint) {
		this.stoppingPoint = stoppingPoint;
	}

	protected void setPowerLevel(int powerLevel) {
		this.powerLevel = powerLevel;
	}

	protected void setSpeedTarget(double speedTarget) {
		this.speedTarget = speedTarget;
	}

	protected void setIsCurrentlyManual(boolean isCurrentlyManual) {
		this.isCurrentlyManual = isCurrentlyManual;
	}

	protected void toggleDoors() {
		doorTarget = !doorTarget;
	}

	protected void openDoors() {
		doorTarget = true;
	}

	protected void closeDoors() {
		doorTarget = false;
	}

	protected boolean checkForUpdate() {
		final boolean needsUpdate = Math.abs(stoppingPoint - oldStoppingPoint) > 0.01 || doorTarget != oldDoorTarget || powerLevel != oldPowerLevel || Math.abs(speedTarget - oldSpeedTarget) > 0.01 || isCurrentlyManual != oldIsCurrentlyManual || hasRidingEntityUpdate;
		oldStoppingPoint = stoppingPoint;
		oldDoorTarget = doorTarget;
		oldPowerLevel = powerLevel;
		oldSpeedTarget = speedTarget;
		oldIsCurrentlyManual = isCurrentlyManual;
		hasRidingEntityUpdate = false;
		return needsUpdate;
	}

	protected void setRoutePlatformInfo(@Nullable Depot depot, int currentIndex) {
		if (depot == null) {
			previousRouteId = 0;
			previousPlatformId = 0;
			previousStationId = 0;
			previousRouteColor = 0;
			previousRouteName = "";
			previousRouteNumber = "";
			previousRouteType = RouteType.NORMAL;
			previousRouteCircularState = Route.CircularState.NONE;
			previousStationName = "";
			previousRouteDestination = "";

			thisRouteId = 0;
			thisPlatformId = 0;
			thisStationId = 0;
			thisRouteColor = 0;
			thisRouteName = "";
			thisRouteNumber = "";
			thisRouteType = RouteType.NORMAL;
			thisRouteCircularState = Route.CircularState.NONE;
			thisStationName = "";
			thisRouteDestination = "";

			nextRouteId = 0;
			nextPlatformId = 0;
			nextStationId = 0;
			nextRouteColor = 0;
			nextRouteName = "";
			nextRouteNumber = "";
			nextRouteType = RouteType.NORMAL;
			nextRouteCircularState = Route.CircularState.NONE;
			nextStationName = "";
			nextRouteDestination = "";
		} else {
			final int newStopIndex = immutablePath.get(currentIndex).getStopIndex();
			if (newStopIndex == stopIndex) {
				return;
			} else {
				stopIndex = newStopIndex;
			}

			final VehiclePlatformRouteInfo vehiclePlatformRouteInfo = depot.getVehiclePlatformRouteInfo(newStopIndex);

			previousRouteId = getId(vehiclePlatformRouteInfo.previousRoute);
			previousPlatformId = getId(vehiclePlatformRouteInfo.previousPlatform);
			previousStationId = getStationId(vehiclePlatformRouteInfo.previousPlatform);
			previousRouteColor = getColor(vehiclePlatformRouteInfo.previousRoute);
			previousRouteName = getName(vehiclePlatformRouteInfo.previousRoute);
			previousRouteNumber = getRouteNumber(vehiclePlatformRouteInfo.previousRoute);
			previousRouteType = getRouteType(vehiclePlatformRouteInfo.previousRoute);
			previousRouteCircularState = getRouteCircularState(vehiclePlatformRouteInfo.previousRoute);
			previousStationName = getStationName(vehiclePlatformRouteInfo.previousPlatform);
			previousRouteDestination = getRouteDestination(vehiclePlatformRouteInfo.previousRoute, 0);

			thisRouteId = getId(vehiclePlatformRouteInfo.thisRoute);
			thisPlatformId = getId(vehiclePlatformRouteInfo.thisPlatform);
			thisStationId = getStationId(vehiclePlatformRouteInfo.thisPlatform);
			thisRouteColor = getColor(vehiclePlatformRouteInfo.thisRoute);
			thisRouteName = getName(vehiclePlatformRouteInfo.thisRoute);
			thisRouteNumber = getRouteNumber(vehiclePlatformRouteInfo.thisRoute);
			thisRouteType = getRouteType(vehiclePlatformRouteInfo.thisRoute);
			thisRouteCircularState = getRouteCircularState(vehiclePlatformRouteInfo.thisRoute);
			thisStationName = getStationName(vehiclePlatformRouteInfo.thisPlatform);
			thisRouteDestination = getRouteDestination(vehiclePlatformRouteInfo.thisRoute, vehiclePlatformRouteInfo.platformIndexInRoute);

			nextRouteId = getId(vehiclePlatformRouteInfo.nextRoute);
			nextPlatformId = getId(vehiclePlatformRouteInfo.nextPlatform);
			nextStationId = getStationId(vehiclePlatformRouteInfo.nextPlatform);
			nextRouteColor = getColor(vehiclePlatformRouteInfo.nextRoute);
			nextRouteName = getName(vehiclePlatformRouteInfo.nextRoute);
			nextRouteNumber = getRouteNumber(vehiclePlatformRouteInfo.nextRoute);
			nextRouteType = getRouteType(vehiclePlatformRouteInfo.nextRoute);
			nextRouteCircularState = getRouteCircularState(vehiclePlatformRouteInfo.nextRoute);
			nextStationName = getStationName(vehiclePlatformRouteInfo.nextPlatform);
			nextRouteDestination = getRouteDestination(vehiclePlatformRouteInfo.nextRoute, 0);

			isTerminating = vehiclePlatformRouteInfo.thisRoute != null && vehiclePlatformRouteInfo.platformIndexInRoute >= vehiclePlatformRouteInfo.thisRoute.getRoutePlatforms().size() - 1;

			interchangeColorsForStationNameList.clear();
			final Station station = vehiclePlatformRouteInfo.nextPlatform == null ? null : vehiclePlatformRouteInfo.nextPlatform.area;
			if (station != null) {
				station.getInterchangeStationNameToColorToRouteNamesMap(true).forEach((stationName, colorToRouteNames) -> {
					final InterchangeColorsForStationName interchangeColorsForStationName = new InterchangeColorsForStationName(stationName);
					colorToRouteNames.forEach((color, routeNames) -> {
						final InterchangeRouteNamesForColor interchangeRouteNamesForColor = new InterchangeRouteNamesForColor(color);
						interchangeRouteNamesForColor.addRouteNames(routeNames);
						interchangeColorsForStationName.addColor(interchangeRouteNamesForColor);
					});
					interchangeColorsForStationNameList.add(interchangeColorsForStationName);
				});
			}
		}
	}

	BooleanBooleanImmutablePair containsDriverAndDoorOverride() {
		boolean containsDriver = false;
		boolean doorOverride = false;
		for (final VehicleRidingEntity vehicleRidingEntity : ridingEntities) {
			if (vehicleRidingEntity.isDriver()) {
				containsDriver = true;
			}
			if (vehicleRidingEntity.getDoorOverride()) {
				doorOverride = true;
			}
			if (containsDriver && doorOverride) {
				break;
			}
		}
		return new BooleanBooleanImmutablePair(containsDriver, doorOverride);
	}

	void removeRidingEntitiesIf(Predicate<VehicleRidingEntity> predicate) {
		if (ridingEntities.removeIf(predicate)) {
			hasRidingEntityUpdate = true;
		}
	}

	void addRidingEntities(ObjectOpenHashSet<VehicleRidingEntity> vehicleRidingEntitiesToAdd) {
		if (ridingEntities.addAll(vehicleRidingEntitiesToAdd)) {
			hasRidingEntityUpdate = true;
		}
	}

	boolean hasRidingEntity(UUID uuid) {
		return ridingEntities.stream().anyMatch(vehicleRidingEntity -> vehicleRidingEntity.uuid.equals(uuid));
	}

	public static VehicleExtraData create(
		long depotId, long sidingId, double railLength, ObjectArrayList<VehicleCar> vehicleCars,
		ObjectArrayList<PathData> pathSidingToMainRoute, ObjectArrayList<PathData> pathMainRoute, ObjectArrayList<PathData> pathMainRouteToSiding, PathData defaultPathData,
		boolean repeatInfinitely, double acceleration, double deceleration, boolean isManualAllowed, double maxManualSpeed, long manualToAutomaticTime
	) {
		VehiclePathLayout vehiclePath = VehiclePathLayout.fromCompleteSegments(pathSidingToMainRoute, pathMainRoute, pathMainRouteToSiding, repeatInfinitely);
		if (vehiclePath == null) {
			// Preserve the public factory's existing single-rail fallback, including its repeat metadata.
			final int repeatStartIndex = pathSidingToMainRoute.size();
			final int repeatEndIndex = repeatInfinitely ? repeatStartIndex + pathMainRoute.size() : 0;
			final double totalDistance = repeatInfinitely && repeatEndIndex == 0 ? defaultPathData.getStartDistance() : defaultPathData.getEndDistance();
			vehiclePath = new VehiclePathLayout(ObjectImmutableList.of(defaultPathData), repeatStartIndex, repeatEndIndex, totalDistance);
		}
		return create(depotId, sidingId, railLength, vehicleCars, vehiclePath, acceleration, deceleration, isManualAllowed, maxManualSpeed, manualToAutomaticTime);
	}

	static VehicleExtraData create(
		long depotId, long sidingId, double railLength, ObjectArrayList<VehicleCar> vehicleCars, VehiclePathLayout vehiclePath,
		double acceleration, double deceleration, boolean isManualAllowed, double maxManualSpeed, long manualToAutomaticTime
	) {
		final double newRailLength = Siding.getRailLength(railLength);
		final double newTotalVehicleLength = Siding.getTotalVehicleLength(vehicleCars);
		final double newAcceleration = Siding.roundAcceleration(acceleration);
		final double newDeceleration = Siding.roundAcceleration(deceleration);
		final double defaultPosition = (newRailLength + newTotalVehicleLength) / 2;
		return new VehicleExtraData(depotId, sidingId, newRailLength, newTotalVehicleLength, vehiclePath.repeatStartIndex(), vehiclePath.repeatEndIndex(), newAcceleration, newDeceleration, isManualAllowed, Math.max(Utilities.kilometersPerHourToMetersPerMillisecond(1), maxManualSpeed), manualToAutomaticTime, vehiclePath.totalDistance(), defaultPosition, vehicleCars, vehiclePath.path());
	}

	private static long getId(@Nullable NameColorDataBase data) {
		return data == null ? 0 : data.getId();
	}

	private static String getName(@Nullable NameColorDataBase data) {
		return data == null ? "" : data.getName();
	}

	private static int getColor(@Nullable NameColorDataBase data) {
		return data == null ? 0 : data.getColor();
	}

	private static long getStationId(@Nullable Platform platform) {
		return platform == null ? 0 : getId(platform.area);
	}

	private static String getStationName(@Nullable Platform platform) {
		return platform == null ? "" : getName(platform.area);
	}

	private static String getRouteNumber(@Nullable Route route) {
		return route == null ? "" : route.getRouteNumber();
	}

	private static RouteType getRouteType(@Nullable Route route) {
		return route == null ? RouteType.NORMAL : route.getRouteType();
	}

	private static Route.CircularState getRouteCircularState(@Nullable Route route) {
		return route == null ? Route.CircularState.NONE : route.getCircularState();
	}

	private static String getRouteDestination(@Nullable Route route, int stopIndex) {
		return route == null ? "" : route.getDestination(stopIndex);
	}

	public static class VehiclePlatformRouteInfo {

		@Nullable
		private final Platform previousPlatform;
		@Nullable
		private final Platform thisPlatform;
		@Nullable
		private final Platform nextPlatform;
		@Nullable
		private final Route previousRoute;
		@Nullable
		private final Route thisRoute;
		@Nullable
		private final Route nextRoute;
		private final int platformIndexInRoute;

		public VehiclePlatformRouteInfo(@Nullable Platform previousPlatform, @Nullable Platform thisPlatform, @Nullable Platform nextPlatform, @Nullable Route previousRoute, @Nullable Route thisRoute, @Nullable Route nextRoute, int platformIndexInRoute) {
			this.previousPlatform = previousPlatform;
			this.thisPlatform = thisPlatform;
			this.nextPlatform = nextPlatform;
			this.previousRoute = previousRoute;
			this.thisRoute = thisRoute;
			this.nextRoute = nextRoute;
			this.platformIndexInRoute = platformIndexInRoute;
		}
	}
}
