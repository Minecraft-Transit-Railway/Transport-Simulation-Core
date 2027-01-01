package org.mtr.core.data;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.longs.*;
import it.unimi.dsi.fastutil.objects.*;
import lombok.extern.log4j.Log4j2;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessagePacker;
import org.mtr.core.directions.DirectionsFinder;
import org.mtr.core.generated.data.SidingSchema;
import org.mtr.core.generated.data.VehicleSchema;
import org.mtr.core.oba.*;
import org.mtr.core.operation.ArrivalResponse;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.ConditionalList;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.util.Collections;
import java.util.Random;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * A single platform / parking spot inside a {@link Depot} that owns its own physical track
 * (between the depot's main loop and the siding tail) and the {@link Vehicle} fleet currently
 * dispatched along it.
 *
 * <p>Sidings are the unit at which the simulator generates and stores paths, dispatches vehicles
 * for each timetabled departure, and reports OBA arrivals / trip details.</p>
 */
@Log4j2
public final class Siding extends SidingSchema implements Utilities {

	@Nullable
	private PathData defaultPathData;
	private @Nullable SidingSignalingPlan signalingPlan;
	private PathSignalConfiguration.@Nullable Snapshot pendingPathSignals;
	private double timeOffsetForRepeating;

	private final ObjectArrayList<SidingPathFinder<Siding, Platform>> sidingPathFinderSidingToMainRoute = new ObjectArrayList<>();
	private final ObjectArrayList<SidingPathFinder<Platform, Siding>> sidingPathFinderMainRouteToSiding = new ObjectArrayList<>();
	private final ObjectArrayList<PathData> pathMainRoute = new ObjectArrayList<>();
	/**
	 * Vehicles on this siding; also doubles as an ID map
	 */
	private final Long2ObjectOpenHashMap<Vehicle> vehicleIdMap = new Long2ObjectOpenHashMap<>();
	// A non-null list (even an empty one) is authoritative until init completes.
	private @Nullable ObjectArrayList<VehicleSchema.Fields> pendingVehicles;
	TrainSimulationState.@Nullable Pending pendingRecovery;
	int timetablePosition = -1;
	int timetableSize;
	private boolean initialized;

	/**
	 * Trips this siding will serve
	 */
	private final ObjectArrayList<Trip> trips = new ObjectArrayList<>();
	/**
	 * Mapping of platform ID to stop times
	 */
	private final Long2ObjectAVLTreeMap<ObjectArraySet<Trip.StopTime>> platformTripStopTimes = new Long2ObjectAVLTreeMap<>();
	/**
	 * Absolute departures (millis after 12am UTC) for this siding only
	 */
	private final LongArrayList departures = new LongArrayList();
	private final LongArrayList tempReturnTimes = new LongArrayList();

	// A ready train may wait for access. The timetable request owns no route resources.
	private static final long MAX_DISPATCH_DELAY_MILLIS = MILLIS_PER_MINUTE;
	@Nullable WaitingDeparture waitingDeparture;

	/**
	 * Current path speed changes, used for calculating duration along path
	 */
	private final ObjectArrayList<TimeSegment> timeSegments = new ObjectArrayList<>();
	/**
	 * Mapping of departure indices to real time vehicle times
	 */
	private final Long2ObjectOpenHashMap<LongObjectImmutablePair<Vehicle>> vehicleTimesAlongRoute = new Long2ObjectOpenHashMap<>();

	private static final Random RANDOM = new Random();

	public Siding(Position position1, Position position2, double railLength, TransportMode transportMode, Data data) {
		super(getRailLength(railLength), position1, position2, transportMode, data);
	}

	public Siding(Fields fields, Data data) {
		super(fields, data);
		pendingVehicles = fields.vehicles;
	}

	@Override
	public boolean applyRequestFields(Request request) {
		if (!super.applyRequestFields(request)) {
			return false;
		}
		clearIdleVehicles();
		return true;
	}

	@Override
	@Nullable
	public Depot getArea() {
		return (Depot) super.getArea();
	}

	public void clearIdleVehicles() {
		waitingDeparture = null;
		final ObjectIterator<Long2ObjectMap.Entry<Vehicle>> iterator = vehicleIdMap.long2ObjectEntrySet().fastIterator();
		while (iterator.hasNext()) {
			final Long2ObjectMap.Entry<Vehicle> entry = iterator.next();
			if (!entry.getValue().getIsOnRoute()) {
				endSignalingRun(entry.getValue());
				iterator.remove();
			}
		}
	}

	@Override
	protected void encodeVehicles(MessagePacker out) throws IOException {
		if (pendingVehicles != null) {
			out.packArrayHeader(pendingVehicles.size());
			for (final VehicleSchema.Fields vehicle : pendingVehicles) {
				vehicle.encodeAllSaved(out);
			}
		} else {
			out.packArrayHeader(vehicleIdMap.size());
			for (final Vehicle vehicle : vehicleIdMap.values()) {
				vehicle.encodeAllSaved(out);
			}
		}
	}

	/** A staged train fleet stays private until the dimension's interlocking has been checked. */
	public void init() {
		final Depot area = getArea();
		if (initialized || area == null || tick() || defaultPathData == null || pendingPathSignals != null) {
			return;
		}
		// tick() can have completed path generation before it resolved the parking rail.
		if (signalingPlan == null) {
			if (pendingRecovery == null || pendingRecovery.legacy()) {
				generatePathDistancesAndTimeSegments(currentPathSignals());
			} else if (pendingRecovery.canCompile(this) && data instanceof Simulator simulator &&
					pathSidingToMainRoute.stream().allMatch(section -> section.matchesPublishedTrainRail(simulator)) &&
					pathMainRouteToSiding.stream().allMatch(section -> section.matchesPublishedTrainRail(simulator)) &&
					area.getPath().stream().allMatch(section -> section.matchesPublishedTrainRail(simulator))) {
				generatePathDistancesAndTimeSegments(pendingRecovery.signals());
			} else {
				discardPublishedPath();
			}
		}
		if (pendingRecovery == null && pendingVehicles != null && data instanceof Simulator) {
			for (final Vehicle vehicle : takeSavedVehicles()) {
				if (vehicle.getIsOnRoute() && signalingPlan != null && (!signalingPlan.canDispatch() || signalingPlan.publishedSignals().usePathBasedSignaling())) {
					log.warn("Skipping vehicle {} without authority on siding {}", vehicle.getId(), id);
					continue;
				}
				if (vehicleIdMap.put(vehicle.getId(), vehicle) != null) {
					log.warn("Duplicate vehicle {} on siding {}, using last entry", vehicle.getId(), id);
				}
			}
		}
		setAcceleration(acceleration);
		setDeceleration(deceleration);
		initialized = true;
	}

	Simulator simulator() {
		return (Simulator) data;
	}

	ObjectArrayList<Vehicle> takeSavedVehicles() {
		final var fields = pendingVehicles;
		pendingVehicles = null;
		final var vehicles = new ObjectArrayList<Vehicle>();
		if (fields == null || fields.isEmpty()) return vehicles;
		final Depot depot = getArea();
		if (depot == null || defaultPathData == null || !(data instanceof Simulator simulator)) {
			throw new IllegalStateException("Missing depot or parking rail");
		}
		for (final VehicleSchema.Fields vehicle : fields) {
			vehicles.add(new Vehicle(vehicle, createExtraData(depot, defaultPathData), this, simulator));
		}
		return vehicles;
	}

	void restoreVehicle(Vehicle vehicle) {
		vehicleIdMap.put(vehicle.getId(), vehicle);
	}

	void discardPublishedPath() {
		signalingPlan = null;
		cancelRouteGeneration();
		pathMainRoute.clear();
		departures.clear();
	}

	@Nullable
	SidingSignalingPlan getSignalingPlan() {
		return signalingPlan;
	}

	private VehicleExtraData createExtraData(Depot area, PathData defaultPathData) {
		if (signalingPlan != null) {
			return VehicleExtraData.create(area.getId(), id, railLength, vehicleCars, signalingPlan.vehiclePath(), acceleration, deceleration, getIsManual(), maxManualSpeed, manualToAutomaticTime);
		}
		return VehicleExtraData.create(area.getId(), id, railLength, vehicleCars, pathSidingToMainRoute, pathMainRoute, pathMainRouteToSiding, defaultPathData, area.getRepeatInfinitely(), acceleration, deceleration, getIsManual(), maxManualSpeed, manualToAutomaticTime);
	}

	public void clearVehicles() {
		pendingVehicles = null;
		clearActiveVehicles();
	}

	/** Time catch-up can discard deployed vehicles only after they were bound to a depot. */
	private void endSignalingRun(Vehicle vehicle) {
		if (data instanceof Simulator simulator) simulator.trainSignaling.endRun(vehicle);
	}

	public void clearActiveVehicles() {
		waitingDeparture = null;
		vehicleIdMap.values().forEach(this::endSignalingRun);
		vehicleIdMap.clear();
	}

	private PathSignalConfiguration.Snapshot currentPathSignals() {
		final Depot depot = getArea();
		return data instanceof Simulator simulator && depot != null ? simulator.pathSignals.snapshot(depot.getUsePathBasedSignaling()) : PathSignalConfiguration.Snapshot.SIMPLE;
	}

	public void generateRoute(Platform firstPlatform, @Nullable Platform lastPlatform, int stopIndex, long cruisingAltitude) {
		generateRoute(firstPlatform, lastPlatform, stopIndex, currentPathSignals());
	}

	void cancelRouteGeneration() {
		pendingPathSignals = null;
		pathSidingToMainRoute.clear();
		pathMainRouteToSiding.clear();
		sidingPathFinderSidingToMainRoute.clear();
		sidingPathFinderMainRouteToSiding.clear();
	}

	void generateRoute(Platform firstPlatform, @Nullable Platform lastPlatform, int stopIndex, PathSignalConfiguration.Snapshot pathSignals) {
		cancelRouteGeneration();
		signalingPlan = null;
		clearActiveVehicles();
		departures.clear();
		final Depot area = getArea();
		if (area != null) area.startGeneratingPath(this);
		pendingPathSignals = pathSignals;
		sidingPathFinderSidingToMainRoute.add(new SidingPathFinder<>(data, this, firstPlatform, -1));
		if (lastPlatform != null) {
			sidingPathFinderMainRouteToSiding.add(new SidingPathFinder<>(data, lastPlatform, this, stopIndex));
		}
	}

	public boolean tick() {
		final Depot area = getArea();
		if (pendingPathSignals != null) {
			final long altitude = area == null ? 0 : area.getCruisingAltitude();
			SidingPathFinder.findPathTick(pathSidingToMainRoute, sidingPathFinderSidingToMainRoute, altitude, () -> {}, failed -> {});
			SidingPathFinder.findPathTick(pathMainRouteToSiding, sidingPathFinderMainRouteToSiding, altitude, () -> {
				if (area != null && SidingPathFinder.overlappingPaths(area.getPath(), pathMainRouteToSiding)) {
					pathMainRouteToSiding.removeFirst();
				}
			}, failed -> {});
			if (sidingPathFinderSidingToMainRoute.isEmpty() && sidingPathFinderMainRouteToSiding.isEmpty()) {
				finishGeneratingPath(area);
			}
		}

		// Attempt to find a corresponding rail for this siding and return true if failed
		if (defaultPathData == null) {
			final Rail rail = Data.tryGet(data.positionsToRail, position1, position2);
			if (rail == null) {
				// Ensure depot generation is unblocked before this invalid siding is removed
				if (!sidingPathFinderSidingToMainRoute.isEmpty() || !sidingPathFinderMainRouteToSiding.isEmpty()) {
					cancelRouteGeneration();
					if (area != null) area.finishGeneratingPath(this, "invalid_rail");
				}
			} else {
				defaultPathData = new PathData(rail, id, 1, -1, 0, rail.railMath.getLength(), position1, rail.getStartAngle(position1), position2, rail.getStartAngle(position2));
			}
			return defaultPathData == null;
		} else {
			return false;
		}
	}

	public void initVehiclePositions(Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>> vehiclePositions) {
		vehicleIdMap.values().forEach(vehicle -> vehicle.initVehiclePositions(vehiclePositions));
	}

	/**
	 * Simulate this siding's vehicles for one tick and refresh runtime vehicle ID caches used by passenger boarding and arrivals payload enrichment.
	 */
	public void simulateVehicles(long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions) {
		final Depot area = getArea();
		vehicleTimesAlongRoute.clear();

		if (pendingVehicles != null) {
			init();
			if (pendingVehicles != null) {
				return;
			}
		}
		if (area == null) {
			signalingPlan = null;
			clearActiveVehicles();
			pathMainRoute.clear();
			pathSidingToMainRoute.clear();
			pathMainRouteToSiding.clear();
			return;
		}

		int trainsAtDepot = 0;
		boolean spawnTrain = true;

		final ObjectArraySet<Vehicle> trainsToRemove = new ObjectArraySet<>();
		final LongOpenHashSet visitedDepartureIndices = new LongOpenHashSet();
		for (final Vehicle vehicle : vehicleIdMap.values()) {
			vehicle.simulate(millisElapsed, vehiclePositions, vehicleTimesAlongRoute);

			if (vehicle.closeToDepot()) {
				spawnTrain = false;
			}

			if (vehicle.getIsOnRoute()) {
				if (!getIsUnlimited()) {
					final long departureIndex = vehicle.getDepartureIndex();
					if (departureIndex < 0 && !getIsManual() || departureIndex >= departures.size() || visitedDepartureIndices.contains(departureIndex)) {
						trainsToRemove.add(vehicle);
					} else {
						visitedDepartureIndices.add(departureIndex);
					}
				}

				if (getIsManual() && departures.isEmpty()) {
					departures.add(vehicle.getSidingDepartureTime() - MILLIS_PER_DAY);
				}
			} else {
				trainsAtDepot++;

				if (trainsAtDepot > 1) {
					trainsToRemove.add(vehicle);
				} else if (!pathSidingToMainRoute.isEmpty() && !getIsManual()) {
					tryDispatch(vehicle, area, millisElapsed, vehiclePositions);
				}

				if (getIsManual()) {
					departures.clear();
				}
			}
		}

		if (vehiclePositions != null && (trainsAtDepot == 0 || getIsManual() || pathSidingToMainRoute.isEmpty())) waitingDeparture = null;

		if (defaultPathData != null && !vehicleCars.isEmpty() && spawnTrain && (getIsUnlimited() || vehicleIdMap.size() < getMaxVehicles())) {
			final Vehicle vehicle = new Vehicle(createExtraData(area, defaultPathData), this, transportMode, (Simulator) data);
			vehicleIdMap.put(vehicle.getId(), vehicle);
		}

		if (!trainsToRemove.isEmpty()) {
			trainsToRemove.forEach(vehicle -> {
				endSignalingRun(vehicle);
				vehicleIdMap.remove(vehicle.getId());
			});
		}
	}

	public void startGeneratingDepartures() {
		departures.clear();
		tempReturnTimes.clear();
		for (int i = 0; i < maxVehicles; i++) {
			tempReturnTimes.add(0);
		}
	}

	public boolean addDeparture(long departure) {
		final Depot area = getArea();
		if (getIsManual() || transportMode == TransportMode.TRAIN && (signalingPlan == null || !signalingPlan.canDispatch())) {
			return false;
		} else if (getIsUnlimited()) {
			departures.add(departure);
			return true;
		}

		if (!timeSegments.isEmpty() && area != null) {
			final long journeyTime = getJourneyTime();
			for (int i = 0; i < tempReturnTimes.size(); i++) {
				if (departure >= tempReturnTimes.getLong(i)) {
					departures.add(departure);
					tempReturnTimes.set(i, area.getRepeatInfinitely() ? Long.MAX_VALUE : departure + journeyTime);
					return true;
				}
			}
		}

		return false;
	}

	public double getTimeAlongRoute(double railProgress) {
		final int index = Utilities.getIndexFromConditionalList(timeSegments, railProgress);
		return index < 0 ? -1 : timeSegments.get(index).getTimeAlongRoute(railProgress);
	}

	public void updateVehicleRidingEntities(long vehicleId, ObjectArrayList<VehicleRidingEntity> vehicleRidingEntities) {
		for (final Vehicle vehicle : vehicleIdMap.values()) {
			if (vehicle.getId() == vehicleId) {
				vehicle.updateRidingEntities(vehicleRidingEntities);
				break;
			}
		}
	}

	public void iterateVehiclesAndRidingEntities(BiConsumer<VehicleExtraData, VehicleRidingEntity> consumer) {
		for (final Vehicle vehicle : vehicleIdMap.values()) {
			final VehicleExtraData extraData = vehicle.getVehicleExtraData();
			extraData.iterateRidingEntities(rider -> consumer.accept(extraData, rider));
		}
	}

	/**
	 * Iterate currently active vehicles on this siding.
	 */
	public void iterateVehicles(Consumer<Vehicle> consumer) {
		vehicleIdMap.values().forEach(consumer);
	}

	/**
	 * Look up a vehicle by ID on this siding.
	 *
	 * @param vehicleId the vehicle ID to find
	 * @return the vehicle, or {@code null} if not on this siding
	 */
	@Nullable
	public Vehicle getVehicleById(long vehicleId) {
		return vehicleIdMap.get(vehicleId);
	}

	/**
	 * Build sorted arrivals for one platform, including realtime passenger counts when a concrete
	 * serving vehicle is available.
	 */
	public void getArrivals(long currentMillis, Platform platform, long count, ObjectArrayList<ArrivalResponse> arrivalResponseList) {
		final long[] maxArrivalAndCount = {0, 0};
		final ObjectArrayList<ArrivalResponse> tempArrivalResponseList = new ObjectArrayList<>();

		iterateArrivals(currentMillis, platform.getId(), 0, MILLIS_PER_DAY, (vehicle, trip, tripStopIndex, stopTime, scheduledArrivalTime, scheduledDepartureTime, predicted, deviation, departureIndex, departureOffset) -> {
			if (scheduledArrivalTime + deviation < maxArrivalAndCount[0] || maxArrivalAndCount[1] < count) {
				final ArrivalResponse arrivalResponse = new ArrivalResponse(stopTime.customDestination, scheduledArrivalTime + deviation, scheduledDepartureTime + deviation, deviation, predicted, departureIndex, stopTime.tripStopIndex, trip.route, platform);
				arrivalResponse.setCarDetails(getVehicleCars(), vehicle == null ? null : vehicle.passengers);
				tempArrivalResponseList.add(arrivalResponse);
				maxArrivalAndCount[0] = Math.max(maxArrivalAndCount[0], scheduledArrivalTime + deviation);
				maxArrivalAndCount[1]++;
			}
		});

		Collections.sort(tempArrivalResponseList);
		for (int i = 0; i < Math.min(tempArrivalResponseList.size(), count); i++) {
			arrivalResponseList.add(tempArrivalResponseList.get(i));
		}
	}

	/**
	 * Gets the departures for the {@link DirectionsFinder}.
	 *
	 * @param currentMillis the current time
	 * @param departures    the map to be written to, using the route ID mapped to the {@link Route} and departures at the last platform
	 */
	public void getDeparturesForDirections(long currentMillis, Long2ObjectOpenHashMap<ObjectObjectImmutablePair<Route, LongArrayList>> departures) {
		getDeparturesAtEndOfRoute(
			currentMillis,
			(route, scheduledDepartureTime, deviation) -> departures.computeIfAbsent(route.getId(), key -> new ObjectObjectImmutablePair<>(route, new LongArrayList())).right().add(scheduledDepartureTime + deviation)
		);
	}

	/**
	 * Gets the departures for the online system map for showing realtime vehicle positions.
	 *
	 * @param currentMillis the current time
	 * @param departures    the map to be written to, using the {@link Route} hex ID mapped to departures at the last platform for deviation
	 */
	public void getDeparturesForMap(long currentMillis, Object2ObjectAVLTreeMap<String, Long2ObjectAVLTreeMap<LongArrayList>> departures) {
		getDeparturesAtEndOfRoute(
			currentMillis,
			(route, scheduledDepartureTime, deviation) -> departures.computeIfAbsent(route.getHexId(), key -> new Long2ObjectAVLTreeMap<>()).computeIfAbsent(deviation, key -> new LongArrayList()).add(scheduledDepartureTime - currentMillis)
		);
	}

	public void getOBAArrivalsAndDeparturesElementsWithTripsUsed(SingleElement<StopWithArrivalsAndDepartures> singleElement, StopWithArrivalsAndDepartures stopWithArrivalsAndDepartures, long currentMillis, Platform platform, int millsBefore, int millisAfter) {
		final ObjectAVLTreeSet<String> addedTripIds = new ObjectAVLTreeSet<>();
		iterateArrivals(currentMillis, platform.getId(), millsBefore, millisAfter, (vehicle, trip, tripStopIndex, stopTime, scheduledArrivalTime, scheduledDepartureTime, predicted, deviation, departureIndex, departureOffset) -> {
			final String tripId = trip.getTripId(departureIndex, departureOffset);
			stopWithArrivalsAndDepartures.add(ArrivalAndDeparture.create(
				trip,
				tripId,
				platform,
				stopTime,
				transportMode.continuousMovement ? currentMillis + Depot.CONTINUOUS_MOVEMENT_FREQUENCY : scheduledArrivalTime,
				transportMode.continuousMovement ? currentMillis + Depot.CONTINUOUS_MOVEMENT_FREQUENCY : scheduledDepartureTime,
				predicted,
				deviation,
				getOBAOccupancyStatus(predicted),
				getOBAVehicleId(departureIndex),
				getOBAFrequencyElement(currentMillis),
				new TripStatus(
					tripId,
					stopTime,
					"",
					"",
					getOBAOccupancyStatus(predicted),
					predicted,
					currentMillis,
					deviation,
					getOBAVehicleId(departureIndex),
					getOBAFrequencyElement(currentMillis)
				)
			));
			if (!addedTripIds.contains(tripId)) {
				singleElement.addTrip(trip.getOBATripElement(tripId, departureIndex));
				addedTripIds.add(tripId);
			}
		});
		stopWithArrivalsAndDepartures.sort();
	}

	public void getOBATripDetailsWithDataUsed(SingleElement<TripDetails> singleElement, long currentMillis, int tripIndex, int departureIndex, long departureOffset) {
		final Trip trip = Utilities.getElement(trips, tripIndex);
		if (trip != null) {
			trip.getOBATripDetailsWithDataUsed(
				singleElement,
				currentMillis,
				Utilities.getElement(departures, departureIndex, 0L) + departureOffset * getRepeatInterval(MILLIS_PER_DAY),
				departureIndex,
				departureOffset,
				Utilities.getElement(trips, tripIndex + 1),
				Utilities.getElement(trips, tripIndex - 1)
			);
		}
	}

	public TripStatus getOBATripStatus(long currentMillis, Trip.StopTime stopTime, int departureIndex, long departureOffset, String closestStop, String nextStop) {
		final VehicleDeviationInfo vehicleDeviationInfo = getVehicleDeviationInfo(currentMillis, departureIndex, departureOffset);
		return new TripStatus(
			stopTime.trip.getTripId(departureIndex, departureOffset),
			stopTime,
			closestStop,
			nextStop,
			getOBAOccupancyStatus(vehicleDeviationInfo.predicted),
			vehicleDeviationInfo.predicted,
			currentMillis,
			vehicleDeviationInfo.deviation,
			getOBAVehicleId(departureIndex),
			getOBAFrequencyElement(currentMillis)
		);
	}

	@Nullable
	public Frequency getOBAFrequencyElement(long currentMillis) {
		return transportMode.continuousMovement ? new Frequency(currentMillis) : null;
	}

	long getJourneyTime() {
		final TimeSegment lastTimeSegment = Utilities.getElement(timeSegments, -1);
		return lastTimeSegment == null ? 0 : (long) Math.ceil(lastTimeSegment.startTime + lastTimeSegment.startSpeed / lastTimeSegment.acceleration);
	}

	void writePathCache() {
		PathData.writePathCache(pathSidingToMainRoute, data, transportMode);
		PathData.writePathCache(pathMainRouteToSiding, data, transportMode);
	}

	long getRepeatInterval(long defaultAmount) {
		final Depot area = getArea();
		if (area == null) {
			return defaultAmount;
		} else if (transportMode.continuousMovement) {
			return (long) Depot.CONTINUOUS_MOVEMENT_FREQUENCY * area.savedRails.size();
		} else if (area.getRepeatInfinitely()) {
			return Math.round(timeOffsetForRepeating);
		} else if (data instanceof final Simulator simulator && !area.getUseRealTime()) {
			return simulator.getGameMillisPerDay() * area.getRepeatDepartures();
		} else {
			return defaultAmount;
		}
	}

	/**
	 * Used by passengers to find a vehicle currently at the platform running on a specified route.
	 *
	 * @return a pair containing the vehicle (null if continuous movement) and whether an arrival was found
	 */
	ObjectBooleanImmutablePair<@Nullable Vehicle> getVehicleDetailsAtPlatform(long routeId, long platformId) {
		final @Nullable Vehicle[] tempVehicles = {null};
		final boolean[] hasArrival = {false};
		iterateArrivals(data.getCurrentMillis(), platformId, 0, 0, (vehicle, trip, tripStopIndex, stopTime, scheduledArrivalTime, scheduledDepartureTime, predicted, deviation, departureIndex, departureOffset) -> {
			if (trip.route.getId() == routeId) {
				tempVehicles[0] = vehicle;
				hasArrival[0] = true;
			}
		});
		return new ObjectBooleanImmutablePair<>(tempVehicles[0], hasArrival[0]);
	}

	/**
	 * Gets the departures at the last platform of each route. Note that departures are different from arrivals; the dwell time at the last platform is included as well.
	 */
	private void getDeparturesAtEndOfRoute(long currentMillis, DepartureConsumer departureConsumer) {
		final Depot area = getArea();
		if (area != null) {
			for (int i = 0; i < area.routes.size(); i++) {
				final Route route = area.routes.get(i);
				final RoutePlatformData routePlatformData = Utilities.getElement(route.getRoutePlatforms(), -1);
				if (routePlatformData == null) {
					continue;
				}

				final long targetRouteId;
				final int targetTripStopIndex;
				final Route nextRoute = Utilities.getElement(area.routes, area.getRepeatInfinitely() && i == area.routes.size() - 1 ? 0 : i + 1);
				final RoutePlatformData nextRoutePlatformData = nextRoute == null ? null : Utilities.getElement(nextRoute.getRoutePlatforms(), 0);
				if (nextRoutePlatformData != null && routePlatformData.platform != null && nextRoutePlatformData.platform != null && routePlatformData.platform.getId() == nextRoutePlatformData.platform.getId()) {
					targetRouteId = nextRoute.getId();
					targetTripStopIndex = 0;
				} else {
					targetRouteId = route.getId();
					targetTripStopIndex = route.getRoutePlatforms().size() - 1;
				}

				if (!transportMode.continuousMovement) {
					iterateArrivals(currentMillis, routePlatformData.platform.getId(), 0, MILLIS_PER_DAY, (vehicle, trip, tripStopIndex, stopTime, scheduledArrivalTime, scheduledDepartureTime, predicted, deviation, departureIndex, departureOffset) -> {
						if (trip.route.getId() == targetRouteId && tripStopIndex == targetTripStopIndex) {
							departureConsumer.accept(route, scheduledDepartureTime, deviation);
						}
					});
				}
			}
		}
	}

	private void tryDispatch(Vehicle vehicle, Depot depot, long millisElapsed,
	                         @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions) {
		final WaitingDeparture request;
		final int departureIndex;
		if (vehiclePositions != null && signalingPlan != null && signalingPlan.routes() != null &&
				transportMode == TransportMode.TRAIN && data instanceof Simulator simulator) {
			request = selectPathDeparture(simulator, depot, vehicle, millisElapsed);
			waitingDeparture = null;
			if (request == null) return;
			departureIndex = request.departureIndex;
		} else {
			request = null;
			departureIndex = matchDeparture();
			if (departureIndex < 0) return;
		}

		if (!transportMode.continuousMovement && vehicleIdMap.values().stream().anyMatch(other -> other.getDepartureIndex() == departureIndex)) {
			if (millisElapsed <= MILLIS_PER_HOUR) log.debug("Already deployed vehicle from {} for departure index {}", getDepotName(), departureIndex);
			return;
		}
		final long scheduledMillis = request == null ? departures.getLong(departureIndex) : request.scheduledMillis;
		if (vehicle.tryStartUp(departureIndex, scheduledMillis, vehiclePositions)) {
			if (transportMode == TransportMode.TRAIN) vehicle.assignedSlot = slot(departureIndex);
		} else if (request != null) {
			waitingDeparture = request;
			if (data instanceof Simulator simulator) simulator.trainSignaling.reportWaitingDeparture(vehicle, false);
		}
	}

	record WaitingDeparture(int departureIndex, long scheduledMillis, long timetableOffset, long repeatInterval, boolean realTime) {
	}

	record TimetableSlot(long offset, long interval, boolean realTime) {}

	TimetableSlot slot(int index) {
		return new TimetableSlot(timetableOffset(index), getRepeatInterval(MILLIS_PER_DAY), getArea().getUseRealTime());
	}

	long timetableOffset(int index) {
		if (index < 0 || index >= departures.size()) return Long.MIN_VALUE;
		return departures.getLong(index) - (getArea().getUseRealTime() ? 0 : simulator().getMillisOfGameMidnight());
	}

	// A row number alone can silently refer to another trip after a timetable rewrite.
	int matchSavedDeparture(long offset) {
		int found = -1;
		for (int i = 0; i < departures.size(); i++) {
			if (timetableOffset(i) != offset) continue;
			if (found >= 0) return -1;
			found = i;
		}
		return found;
	}

	// Select the most recent occurrence, including across midnight. A new request must have
	// actually fallen in this tick's (now - millisElapsed, now] window. Never replay missed slots.
	@Nullable
	private WaitingDeparture selectPathDeparture(Simulator simulator, Depot depot, Vehicle vehicle, long millisElapsed) {
		final long repeatInterval = getRepeatInterval(MILLIS_PER_DAY);
		if (departures.isEmpty() || repeatInterval <= 0) return null;
		final long now = simulator.getCurrentMillis();
		int index = 0;
		long age = repeatInterval;
		for (int i = 0; i < departures.size(); i++) {
			final long elapsed = Math.floorMod(now - departures.getLong(i), repeatInterval);
			if (elapsed < age) {
				index = i;
				age = elapsed;
			}
		}

		// Past half the period, circularDifference would interpret a late vehicle as early.
		final long maxDelay = Math.min(MAX_DISPATCH_DELAY_MILLIS, repeatInterval / 2);
		if (age >= maxDelay) {
			if (waitingDeparture != null && now - waitingDeparture.scheduledMillis >= maxDelay) {
				simulator.trainSignaling.reportWaitingDeparture(vehicle, true);
			}
			return null;
		}

		// setGameTime rewrites the timetable. Compare the slot relative to game midnight
		// without refreshing the original deadline at every clock correction.
		final boolean realTime = depot.getUseRealTime();
		final long offset = timetableOffset(index);
		if (waitingDeparture != null && waitingDeparture.departureIndex == index && waitingDeparture.timetableOffset == offset &&
				waitingDeparture.repeatInterval == repeatInterval && waitingDeparture.realTime == realTime &&
				now >= waitingDeparture.scheduledMillis && now - waitingDeparture.scheduledMillis < maxDelay) {
			return waitingDeparture;
		}
		return age < millisElapsed ? new WaitingDeparture(index, now - age, offset, repeatInterval, realTime) : null;
	}

	private int matchDeparture() {
		final long repeatInterval = getRepeatInterval(0);
		final long offset = departures.isEmpty() || repeatInterval == 0 ? 0 : (data.getCurrentMillis() - departures.getLong(0)) / repeatInterval * repeatInterval;

		for (int i = 0; i < departures.size(); i++) {
			if ((data instanceof final Simulator simulator ? simulator.matchMillis(departures.getLong(i) + offset) : 0) == 0) {
				return i;
			}
		}

		return -1;
	}

	/** Both searches have finished. Capture missing legs before path compilation clears incomplete paths. */
	private void finishGeneratingPath(@Nullable Depot area) {
		final boolean missingExit = pathSidingToMainRoute.isEmpty();
		final boolean missingReturn = area != null && !area.getRepeatInfinitely() && pathMainRouteToSiding.isEmpty();
		writePathCache();
		generatePathDistancesAndTimeSegments(pendingPathSignals);
		pendingPathSignals = null;
		if (area == null) return;

		final String errorKey;
		if (missingExit && missingReturn) errorKey = "siding_paths_not_found";
		else if (missingExit) errorKey = "siding_exit_path_not_found";
		else if (missingReturn) errorKey = "siding_return_path_not_found";
		else if (transportMode == TransportMode.TRAIN) errorKey = signalingPlan == null ? "invalid_rail" : signalingPlan.errorKey();
		else errorKey = null;
		area.finishGeneratingPath(this, errorKey);
	}

	private VehicleDeviationInfo getVehicleDeviationInfo(long currentMillis, int departureIndex, long departureOffset) {
		final Vehicle vehicle;
		final boolean predicted;
		final long deviation;

		if (transportMode.continuousMovement) {
			vehicle = null; // TODO don't return null for continuous movement
			predicted = true;
			deviation = 0;
		} else {
			final LongObjectImmutablePair<Vehicle> timeAlongRoute = vehicleTimesAlongRoute.getOrDefault(departureIndex, new LongObjectImmutablePair<>(-1, null));
			vehicle = timeAlongRoute.right();
			predicted = timeAlongRoute.leftLong() >= 0;
			final long repeatInterval = getRepeatInterval(MILLIS_PER_DAY);
			deviation = predicted ? Utilities.circularDifference(currentMillis - repeatInterval * departureOffset - departures.getLong(getIsManual() ? 0 : departureIndex), timeAlongRoute.leftLong(), repeatInterval) : 0;
		}

		return new VehicleDeviationInfo(vehicle, predicted, deviation);
	}

	private void iterateArrivals(long currentMillis, long platformId, long millsBefore, long millisAfter, ArrivalConsumer arrivalConsumer) {
		final Depot area = getArea();
		if (area == null || departures.isEmpty()) {
			return;
		}

		final ObjectArraySet<Trip.StopTime> tripStopTimes = platformTripStopTimes.get(platformId);
		if (tripStopTimes == null) {
			return;
		}

		final long repeatInterval = getRepeatInterval(MILLIS_PER_DAY);

		tripStopTimes.forEach(stopTime -> {
			final Trip trip = stopTime.trip;

			if (!area.getRepeatInfinitely() || trip.tripIndexInBlock < trips.size() - 1 || stopTime.tripStopIndex < trip.route.getRoutePlatforms().size() - 1) {
				for (int departureIndex = 0; departureIndex < departures.size(); departureIndex++) {
					final long departure = departures.getLong(departureIndex);
					long departureOffset = (currentMillis - (transportMode.continuousMovement ? 0 : millsBefore) - repeatInterval / 2 - stopTime.endTime - departure) / repeatInterval + 1;
					final VehicleDeviationInfo vehicleDeviationInfo = getVehicleDeviationInfo(currentMillis, getIsManual() ? -1 : departureIndex, departureOffset);
					final boolean predicted = vehicleDeviationInfo.predicted;
					final long deviation = vehicleDeviationInfo.deviation;

					while (true) {
						final long scheduledArrivalTime;
						final long scheduledDepartureTime;

						if (transportMode.continuousMovement) {
							scheduledArrivalTime = 0;
							scheduledDepartureTime = 0;
						} else {
							final long offsetMillis = repeatInterval * departureOffset;
							scheduledArrivalTime = stopTime.startTime + offsetMillis + departure;
							scheduledDepartureTime = stopTime.endTime + offsetMillis + departure;
						}

						departureOffset++;

						if (scheduledArrivalTime > currentMillis + millisAfter + repeatInterval / 2) {
							break;
						} else if (!transportMode.continuousMovement) {
							final boolean outOfRange = scheduledDepartureTime + deviation < currentMillis - millsBefore || scheduledArrivalTime + deviation > currentMillis + millisAfter;
							final boolean missedDeparture = !predicted && scheduledArrivalTime - stopTime.startTime + MILLIS_PER_SECOND < currentMillis;
							if (outOfRange || missedDeparture) {
								if (getIsManual()) {
									break;
								} else {
									continue;
								}
							}
						}

						arrivalConsumer.accept(vehicleDeviationInfo.vehicle, trip, stopTime.tripStopIndex, stopTime, scheduledArrivalTime, scheduledDepartureTime, predicted, deviation, getIsManual() ? -1 : departureIndex, departureOffset - 1);

						if (transportMode.continuousMovement || getIsManual()) {
							break;
						}
					}
				}
			}
		});
	}

	private OccupancyStatus getOBAOccupancyStatus(boolean predicted) {
		// TODO implement actual occupancy calculation based on vehicle capacity
		return predicted ? OccupancyStatus.values()[RANDOM.nextInt(OccupancyStatus.values().length - 2)] : OccupancyStatus.NO_DATA_AVAILABLE;
	}

	private String getOBAVehicleId(int departureIndex) {
		final ObjectArrayList<String> vehicleIds = new ObjectArrayList<>();
		vehicleCars.forEach(vehicleCar -> {
			final String vehicleId = vehicleCar.getVehicleId();
			final int index = vehicleId.lastIndexOf("_");
			final String trimmedVehicleId = index < 0 ? vehicleId : vehicleId.substring(0, index);
			if (!vehicleIds.contains(trimmedVehicleId)) {
				vehicleIds.add(trimmedVehicleId);
			}
		});
		return vehicleIds.isEmpty() ? "" : String.format("%s_%s", String.join("_", vehicleIds), departureIndex);
	}

	/**
	 * After a path is set, generate the distance and time values. Should only be called during initialisation and after a path is generated.
	 */
	private void generatePathDistancesAndTimeSegments(PathSignalConfiguration.Snapshot pathSignals) {
		signalingPlan = null;
		final Depot area = getArea();
		clearActiveVehicles();
		pathMainRoute.clear();
		trips.clear();
		platformTripStopTimes.clear();
		timeSegments.clear();

		if (pathSidingToMainRoute.isEmpty() || area == null || area.getPath().isEmpty() || !area.getRepeatInfinitely() && pathMainRouteToSiding.isEmpty()) {
			pathSidingToMainRoute.clear();
			pathMainRouteToSiding.clear();
		} else {
			pathMainRoute.addAll(area.getPath());
			final boolean overlappingFromRepeating = SidingPathFinder.overlappingPaths(pathMainRoute, pathMainRoute);
			final double totalVehicleLength = getTotalVehicleLength(vehicleCars);

			// The first platform may be stored at the end of the siding leg. It still belongs to the main route.
			final boolean sharedFirstRail = SidingPathFinder.overlappingPaths(pathSidingToMainRoute, pathMainRoute);
			final int firstMainRailIndex = pathSidingToMainRoute.size() - (sharedFirstRail ? 1 : 0);
			if (sharedFirstRail) {
				final PathData pathData = pathMainRoute.removeFirst();
				if (area.getRepeatInfinitely() && !overlappingFromRepeating) {
					pathMainRoute.add(pathData);
				}
			} else {
				if (area.getRepeatInfinitely() && overlappingFromRepeating) {
					pathSidingToMainRoute.add(pathMainRoute.removeFirst());
				}
			}

			if (pathMainRoute.isEmpty()) {
				pathSidingToMainRoute.clear();
				pathMainRouteToSiding.clear();
				return;
			}

			if (SidingPathFinder.overlappingPaths(pathMainRoute, pathMainRouteToSiding)) {
				pathMainRouteToSiding.removeFirst();
			}

			SidingPathFinder.generatePathDataDistances(pathSidingToMainRoute, 0);
			SidingPathFinder.generatePathDataDistances(pathMainRoute, Utilities.getElement(pathSidingToMainRoute, -1).getEndDistance());
			SidingPathFinder.generatePathDataDistances(pathMainRouteToSiding, Utilities.getElement(pathMainRoute, -1).getEndDistance());

			final ObjectArrayList<PathData> path = new ObjectArrayList<>();
			path.addAll(pathSidingToMainRoute);
			path.addAll(pathMainRoute);
			path.addAll(pathMainRouteToSiding);

			final double totalDistance = Utilities.getElement(path, -1).getEndDistance();
			final DoubleArrayList stoppingDistances = new DoubleArrayList();
			for (final PathData pathData : path) {
				if (pathData.getDwellTime() > 0) {
					stoppingDistances.add(pathData.getEndDistance());
				}
			}

			final ObjectArrayList<RoutePlatformInfo> routePlatformInfoList = new ObjectArrayList<>();
			for (int i = 0; i < area.routes.size(); i++) {
				final Route route = area.routes.get(i);
				route.durations.clear();
				for (int j = 0; j < route.getRoutePlatforms().size(); j++) {
					final long platformId = route.getRoutePlatforms().get(j).platform.getId();
					if (j == 0 && !routePlatformInfoList.isEmpty() && Utilities.getElement(routePlatformInfoList, -1).platformId == platformId) {
						routePlatformInfoList.removeLast();
					}
					routePlatformInfoList.add(new RoutePlatformInfo(route, i, platformId, route.getDestination(j)));
				}
			}

			double railProgress = (railLength + totalVehicleLength) / 2;
			double nextStoppingDistance = 0;
			double speed = 0;
			double time = 0;
			LongConsumer writeRouteDuration = null;
			int tripStopIndex = 0;
			for (int i = 0; i < path.size(); i++) {
				if (railProgress >= nextStoppingDistance) {
					if (stoppingDistances.isEmpty()) {
						nextStoppingDistance = totalDistance;
					} else {
						nextStoppingDistance = stoppingDistances.removeDouble(0);
					}
				}

				if (i == pathSidingToMainRoute.size()) {
					timeOffsetForRepeating = time; // TODO slight inaccuracy if vehicle length is different from the first platform length
				}

				final PathData pathData = path.get(i);
				final double currentDistance = pathData.getEndDistance();

				while (railProgress < currentDistance) {
					final int speedChange;
					if (nextStoppingDistance - railProgress + 1 < 0.5 * speed * speed / deceleration) {
						// Needs to stop ahead
						speed = Math.max(speed - deceleration, deceleration);
						speedChange = -1;
					} else {
						final double upcomingSlowerSpeed = getUpcomingSlowerSpeed(path, i, railProgress, speed, deceleration);
						if (upcomingSlowerSpeed >= 0 && speed > upcomingSlowerSpeed) {
							// Slower rail ahead
							speed = Math.max(speed - deceleration, upcomingSlowerSpeed);
							speedChange = -1;
						} else {
							// Check current rail speed
							final double railSpeed = pathData.getSpeedLimitMetersPerMillisecond();
							if (railSpeed < speed) {
								speed = Math.max(speed - deceleration, railSpeed);
								speedChange = -1;
							} else if (railSpeed > speed) {
								speed = Math.min(speed + acceleration, railSpeed);
								speedChange = 1;
							} else {
								speedChange = 0;
							}
						}
					}

					if (timeSegments.isEmpty() || Utilities.getElement(timeSegments, -1).speedChange != speedChange) {
						timeSegments.add(new TimeSegment(railProgress, speed, time, speedChange, acceleration, deceleration));
					}

					railProgress = Math.min(railProgress + speed, currentDistance);
					time++;
				}

				if (pathData.getSavedRailBaseId() != 0) {
					final long startTime = Math.round(time);
					time += pathData.getDwellTime();
					final long endTime = Math.round(time);

					while (!routePlatformInfoList.isEmpty()) {
						final RoutePlatformInfo routePlatformInfo = routePlatformInfoList.getFirst();

						if (routePlatformInfo.platformId != pathData.getSavedRailBaseId()) {
							break;
						}

						if (!platformTripStopTimes.containsKey(pathData.getSavedRailBaseId())) {
							platformTripStopTimes.put(pathData.getSavedRailBaseId(), new ObjectArraySet<>());
						}

						final Trip currentTrip = Utilities.getElement(trips, -1);
						if (currentTrip == null || routePlatformInfo.routeIndex != currentTrip.routeIndex) {
							final Trip trip = new Trip(routePlatformInfo.route, routePlatformInfo.routeIndex, trips.size(), this);
							tripStopIndex = 0;
							platformTripStopTimes.get(pathData.getSavedRailBaseId()).add(trip.addStopTime(startTime, endTime, pathData.getSavedRailBaseId(), 0, routePlatformInfo.customDestination));
							trips.add(trip);
						} else {
							platformTripStopTimes.get(pathData.getSavedRailBaseId()).add(currentTrip.addStopTime(startTime, endTime, pathData.getSavedRailBaseId(), tripStopIndex, routePlatformInfo.customDestination));
						}

						if (writeRouteDuration != null) {
							writeRouteDuration.accept(startTime);
						}

						writeRouteDuration = newStartTime -> routePlatformInfo.route.durations.add(newStartTime - endTime);
						tripStopIndex++;
						routePlatformInfoList.removeFirst();
					}
				} else {
					time += pathData.getDwellTime();
				}

				if (i + 1 < path.size() && pathData.isOppositeRail(path.get(i + 1))) {
					railProgress += totalVehicleLength;
				}
			}

			timeOffsetForRepeating = time - timeOffsetForRepeating;
			if (transportMode == TransportMode.TRAIN && data instanceof Simulator simulator) {
				final VehiclePathLayout vehiclePath = VehiclePathLayout.fromCompleteSegments(pathSidingToMainRoute, pathMainRoute, pathMainRouteToSiding, area.getRepeatInfinitely());
				if (vehiclePath != null) {
					final int mainRouteEndIndex = pathSidingToMainRoute.size() + pathMainRoute.size();
					signalingPlan = SidingSignalingPlan.compile(simulator, vehiclePath, pathSignals, firstMainRailIndex, mainRouteEndIndex);
				}
			}
		}
	}

	/**
	 * Finds an upcoming slower rail speed given the current position and speed. A new speed is only returned if the vehicle needs to slow down immediately.
	 *
	 * @return the new slower speed or -1 if no change
	 */
	public static double getUpcomingSlowerSpeed(ObjectList<PathData> path, int currentIndex, double railProgress, double currentSpeed, double deceleration) {
		return getUpcomingSlowerSpeed(path, currentIndex, railProgress, currentSpeed, deceleration, null);
	}

	// Timetable generation passes a finite list. A running train can see real rails beyond the end marker.
	static double getUpcomingSlowerSpeed(ObjectList<PathData> path, int currentIndex, double railProgress, double currentSpeed, double deceleration,
	                                    @Nullable VehiclePathLayout loop) {
		final double stoppingDistance = 0.5 * currentSpeed * currentSpeed / deceleration;
		final int limit = loop == null ? path.size() : loop.endOfSinglePass(currentIndex);
		double railSpeed = -1;
		double bestDistance = 0;

		for (int i = currentIndex + 1; i < limit; i++) {
			// Keep the distance to the next lap's first rail measured from this lap's head.
			final int index = loop == null ? i : loop.pathIndex(i);
			final PathData pathData = Utilities.getElement(path, index);
			if (pathData == null) return -1;
			final double offset = loop != null && i >= loop.repeatEndIndex() ? loop.repeatLength() : 0;
			final double newRailSpeed = pathData.getSpeedLimitMetersPerMillisecond();
			final double distance = pathData.getStartDistance() + offset - railProgress;
			if (newRailSpeed < currentSpeed && distance >= bestDistance && distance <= 0.5 * (currentSpeed * currentSpeed - newRailSpeed * newRailSpeed) / deceleration) {
				railSpeed = newRailSpeed;
				bestDistance = distance;
			}

			if (pathData.getEndDistance() + offset >= railProgress + stoppingDistance) return railSpeed;
		}
		// Preserve the finite path's end-of-journey rule. A very short loop may fit inside the braking distance.
		return loop == null ? -1 : railSpeed;
	}

	private record RoutePlatformInfo(Route route, int routeIndex, long platformId, String customDestination) {

		private RoutePlatformInfo(Route route, int routeIndex, long platformId, @Nullable String customDestination) {
			this.route = route;
			this.routeIndex = routeIndex;
			this.platformId = platformId;
			this.customDestination = customDestination == null ? "" : customDestination;
		}
	}

	private record TimeSegment(double startRailProgress, double startSpeed, double startTime, int speedChange, double acceleration, double deceleration) implements ConditionalList {

		private TimeSegment(double startRailProgress, double startSpeed, double startTime, int speedChange, double acceleration, double deceleration) {
			this.startRailProgress = startRailProgress;
			this.startSpeed = startSpeed;
			this.startTime = startTime;
			this.speedChange = speedChange;
			this.acceleration = roundAcceleration(acceleration);
			this.deceleration = roundAcceleration(deceleration);
		}

		@Override
		public boolean matchesCondition(double value) {
			return value >= startRailProgress;
		}

		private double getTimeAlongRoute(double railProgress) {
			final double distance = railProgress - startRailProgress;
			if (speedChange == 0) {
				return startTime + distance / startSpeed;
			} else {
				final double totalAcceleration = speedChange * (speedChange > 0 ? acceleration : deceleration);
				final double endSpeedSquared = 2 * totalAcceleration * distance + startSpeed * startSpeed;
				return endSpeedSquared < 0 ? -1 : startTime + (distance == 0 ? 0 : (Math.sqrt(endSpeedSquared) - startSpeed) / totalAcceleration);
			}
		}
	}

	private record VehicleDeviationInfo(@Nullable Vehicle vehicle, boolean predicted, long deviation) {
	}

	@FunctionalInterface
	private interface ArrivalConsumer {

		void accept(@Nullable Vehicle vehicle, Trip trip, int tripStopIndex, Trip.StopTime stopTime, long scheduledArrivalTime, long scheduledDepartureTime, boolean predicted, long deviation, int departureIndex, long departureOffset);
	}

	@FunctionalInterface
	private interface DepartureConsumer {

		void accept(Route route, long scheduledDepartureTime, long deviation);
	}
}
