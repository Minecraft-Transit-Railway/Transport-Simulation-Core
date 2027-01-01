package org.mtr.core.data;

import it.unimi.dsi.fastutil.booleans.BooleanBooleanImmutablePair;
import it.unimi.dsi.fastutil.doubles.DoubleDoubleImmutablePair;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongObjectImmutablePair;
import it.unimi.dsi.fastutil.objects.*;
import org.jspecify.annotations.Nullable;
import org.msgpack.core.MessagePacker;
import org.msgpack.core.MessageUnpacker;
import org.mtr.core.data.TrainSignaling.MovementAuthority;
import org.mtr.core.generated.data.VehicleSchema;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Utilities;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static org.mtr.core.serializer.MessagePackReadChecks.expectArray;

/**
 * A simulator vehicle. Each tick resolves signals, dispatch, dwell and driver input before
 * publishing motion controls for client replay. See {@link VehicleCommon} for shared physics.
 */
public class Vehicle extends VehicleSchema {

	/**
	 * The amount of time to check for a blocked status again after detecting a blocked status.
	 */
	private long stoppingCooldown;
	// Server-side path history. The same local position can have a different approach on the first lap.
	private long completedLaps;
	// The timetable may be regenerated while this train is still out.
	Siding.@Nullable TimetableSlot assignedSlot;
	private long deviation;
	private double deviationSpeedAdjustment;
	/**
	 * The time until the vehicle switches from manual to automatic
	 */
	private long manualCooldown;
	private long doorCooldown;
	private boolean atoOverride;
	/**
	 * Last simulator timestamp at which this vehicle moved; used by jam detection.
	 */
	private long lastMovementMillis;

	private final Simulator simulator;
	// Keep the vehicle's own full path even if its siding publishes a new timetable.
	final VehiclePathLayout pathLayout = new VehiclePathLayout(vehicleExtraData.immutablePath,
			vehicleExtraData.getRepeatIndex1(), vehicleExtraData.getRepeatIndex2(), vehicleExtraData.getTotalDistance());
	@Nullable
	private final Siding siding;

	/** Runtime occupancy by car. Restored from the home passengers after all sidings are initialized. */
	public final ObjectImmutableList<ObjectArraySet<Passenger>> passengers = new ObjectImmutableList<>(
		vehicleExtraData.immutableVehicleCars.stream().map(car -> new ObjectArraySet<Passenger>()).toList()
	);

	private static final int DOOR_DELAY = 1000;
	private static final int ROUTE_LOOKAHEAD_MILLIS = 5000;
	/**
	 * Vehicles that do not move for this long while on-route are treated as jammed.
	 */
	private static final long JAM_THRESHOLD = 5 * MILLIS_PER_MINUTE;

	public Vehicle(VehicleExtraData vehicleExtraData, @Nullable Siding siding, TransportMode transportMode, Simulator simulator) {
		super(vehicleExtraData, transportMode, simulator);
		this.siding = siding;
		this.simulator = simulator;
	}

	public Vehicle(Fields fields, VehicleExtraData vehicleExtraData, @Nullable Siding siding, Simulator simulator) {
		super(fields, vehicleExtraData, simulator);
		this.siding = siding;
		this.simulator = simulator;
	}

	/** Only the historical on-route simple fleet lacks a speed adjustment and braking target. */
	void initializeLegacySimpleTrainControls() {
		deviationSpeedAdjustment = 1;
		vehicleExtraData.setStoppingPoint(pathLayout.totalDistance());
	}

	// Extra controls belong to the stop-time fleet, never to network snapshots or ordinary saves.
	void writeTrainState(MessagePacker out) throws IOException {
		out.packArrayHeader(15);
		out.packLong(completedLaps).packBoolean(vehicleExtraData.getDoorMultiplier() > 0).packLong(doorCooldown);
		out.packLong(lastMovementMillis).packLong(deviation).packDouble(deviationSpeedAdjustment);
		out.packDouble(vehicleExtraData.getStoppingPoint()).packDouble(vehicleExtraData.getSpeedTarget()).packInt(vehicleExtraData.getPowerLevel());
		out.packDouble(vehicleExtraData.getTotalVehicleLength()).packDouble(vehicleExtraData.getAcceleration()).packDouble(vehicleExtraData.getDeceleration());
		out.packBoolean(vehicleExtraData.getIsManualAllowed()).packDouble(vehicleExtraData.getRailLength());
		out.packArrayHeader(vehicleExtraData.immutableVehicleCars.size());
		for (final VehicleCar car : vehicleExtraData.immutableVehicleCars) {
			out.packArrayHeader(4).packString(car.getVehicleId()).packDouble(car.getLength()).packDouble(car.getCouplingPadding1(false)).packDouble(car.getCouplingPadding2(false));
		}
	}

	void readTrainState(MessageUnpacker in, long clockShift, boolean pathBased) throws IOException {
		expectArray(in, 15);
		completedLaps = in.unpackLong();
		if (in.unpackBoolean()) vehicleExtraData.openDoors();
		doorCooldown = in.unpackLong();
		lastMovementMillis = Math.addExact(in.unpackLong(), clockShift);
		if (getIsOnRoute() && (pathBased || vehicleExtraData.getIsManualAllowed())) {
			sidingDepartureTime = Math.addExact(sidingDepartureTime, clockShift);
		}
		deviation = in.unpackLong();
		deviationSpeedAdjustment = in.unpackDouble();
		final double target = in.unpackDouble();
		final double speedTarget = in.unpackDouble();
		final int power = in.unpackInt();
		if (completedLaps < 0 || completedLaps > Long.MAX_VALUE / (pathLayout.path().size() + 1L) - 2 ||
				completedLaps > 0 && (pathLayout.repeatEndIndex() == 0 || railProgress < pathLayout.repeatStartDistance()) ||
				doorCooldown < 0 || doorCooldown > DOOR_MOVE_TIME + DOOR_DELAY ||
				!Double.isFinite(deviationSpeedAdjustment) || deviationSpeedAdjustment < 0 || !Double.isFinite(target) ||
				!Double.isFinite(speedTarget) || power < -MAX_POWER_LEVEL - 1 || power > MAX_POWER_LEVEL ||
				!Double.isFinite(speed) || !Double.isFinite(railProgress) ||
				getIsOnRoute() && (railProgress > pathLayout.totalDistance() || nextStoppingIndexAto >= pathLayout.path().size() || nextStoppingIndexManual >= pathLayout.path().size())) {
			throw new IOException("Invalid movement or door state for vehicle " + id);
		}
		if (in.unpackDouble() != vehicleExtraData.getTotalVehicleLength() || in.unpackDouble() != vehicleExtraData.getAcceleration() ||
				in.unpackDouble() != vehicleExtraData.getDeceleration() || in.unpackBoolean() != vehicleExtraData.getIsManualAllowed() ||
				in.unpackDouble() != vehicleExtraData.getRailLength()) throw new IOException("Changed train parameters for vehicle " + id);
		expectArray(in, vehicleExtraData.immutableVehicleCars.size());
		for (final VehicleCar car : vehicleExtraData.immutableVehicleCars) {
			expectArray(in, 4);
			if (!in.unpackString().equals(car.getVehicleId()) || in.unpackDouble() != car.getLength() ||
					in.unpackDouble() != car.getCouplingPadding1(false) || in.unpackDouble() != car.getCouplingPadding2(false)) {
				throw new IOException("Changed consist for vehicle " + id);
			}
		}
		vehicleExtraData.setStoppingPoint(target);
		vehicleExtraData.setSpeedTarget(speedTarget);
		// No driver, PRE reservation or manual request survives a restart. Recheck on the first step.
		vehicleExtraData.setPowerLevel(vehicleExtraData.getIsManualAllowed() ? Math.min(0, power) : power);
	}

	void rebindDeparture(int index) {
		departureIndex = index;
	}

	/**
	 * Keep jam age, cooldowns and an active platform dwell in sync when the simulator deliberately
	 * skips wall-clock time after exhausting its catch-up budget. Otherwise scheduler load shedding
	 * alone could report every vehicle as jammed, leave door/stopping timers stuck in the past, or
	 * make a train dwell for the skipped interval all over again.
	 */
	public void skipSimulationTime(long skippedMillis) {
		lastMovementMillis += skippedMillis;
		stoppingCooldown = Math.max(0, stoppingCooldown - skippedMillis);
		manualCooldown = Math.max(0, manualCooldown - skippedMillis);
		doorCooldown = Math.max(0, doorCooldown - skippedMillis);
		if (getIsOnRoute() && speed == 0 && elapsedDwellTime > 0) {
			// Only advance a dwell that is actually in progress; a train waiting behind a signal keeps
			// elapsedDwellTime at zero and must not be treated as if it had served a platform.
			elapsedDwellTime += skippedMillis;
		}
	}

	public void initVehiclePositions(Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>> vehiclePositions) {
		writeVehiclePositions(Utilities.getIndexFromConditionalList(pathLayout.path(), railProgress), vehiclePositions);
	}

	public void simulate(long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, @Nullable Long2ObjectOpenHashMap<LongObjectImmutablePair<Vehicle>> vehicleTimesAlongRoute) {
		final MovementAuthority authority;
		final long previousLap = completedLaps;
		final double previousHead = railProgress;
		final int currentIndex;
		final BooleanBooleanImmutablePair containsDriverAndDoorOverride = vehicleExtraData.containsDriverAndDoorOverride();
		manualCooldown = vehicleExtraData.getIsManualAllowed() && containsDriverAndDoorOverride.leftBoolean() ? vehicleExtraData.getManualToAutomaticTime() : Math.max(0, manualCooldown - millisElapsed);
		doorCooldown = vehicleExtraData.getDoorMultiplier() > 0 || containsDriverAndDoorOverride.rightBoolean() ? DOOR_MOVE_TIME + DOOR_DELAY : Math.max(0, doorCooldown - millisElapsed);

		final boolean wasOnRoute = getIsOnRoute();
		if (!wasOnRoute || hasReachedDepot()) {
			if (wasOnRoute) {
				simulator.trainSignaling.endRun(this);
				vehicleExtraData.setPowerLevel(Math.min(vehicleExtraData.getPowerLevel(), -1));
				passengers.forEach(ObjectArraySet::clear);
			}
			currentIndex = 0;
			simulateInDepot(vehiclePositions);
			authority = simulator.trainSignaling.authorityFor(this);
		} else {
			authority = simulator.trainSignaling.authorityFor(this);
			currentIndex = Utilities.getIndexFromConditionalList(pathLayout.path(), railProgress);
			if (speed <= 0) {
				// If the vehicle is stopped (at a platform or waiting for a signal)
				speed = 0;
				simulateStopped(millisElapsed, vehiclePositions, currentIndex, authority, containsDriverAndDoorOverride.rightBoolean());
			} else {
				// If the vehicle is moving normally
				simulateMoving(millisElapsed, vehiclePositions, currentIndex, authority);
			}
			if (authority != null && getIsOnRoute()) authority.reportHeadPosition(railProgress);
		}

		stoppingCooldown = Math.max(0, stoppingCooldown - millisElapsed);

		if (vehiclePositions != null && vehiclePositions.size() > 1) {
			if (authority == null && getIsOnRoute() && !transportMode.continuousMovement) {
				simulator.trainSignaling.protectSimpleTrain(this, previousHead);
			}
			final int headIndex = authority != null || pathLayout.repeatEndIndex() > 0 ?
					Utilities.getIndexFromConditionalList(pathLayout.path(), railProgress) : currentIndex;
			writeVehiclePositions(headIndex, vehiclePositions.get(1), completedLaps > previousLap);
		}

		if (vehicleTimesAlongRoute != null) {
			final long timeAlongRoute = getTimeAlongRoute(railProgress);
			if (timeAlongRoute > 0) {
				vehicleTimesAlongRoute.put(departureIndex, new LongObjectImmutablePair<>(timeAlongRoute, this));
			}
		}

		// Remove entities that have dismounted
		vehicleExtraData.removeRidingEntitiesIf(vehicleRidingEntity -> !simulator.isRiding(vehicleRidingEntity.uuid, id));

		// Check jam status. Only vehicles that are actually on a route can jam it; vehicles
		// parked in a siding are expected to be stationary and must not block their own departure.
		if (getIsOnRoute() && simulator.getCurrentMillis() - lastMovementMillis >= JAM_THRESHOLD) {
			simulator.markRouteJammed(vehicleExtraData.getPreviousRouteId());
			simulator.markRouteJammed(vehicleExtraData.getThisRouteId());
			simulator.markRouteJammed(vehicleExtraData.getNextRouteId());
		}

		// Update the manual state for the client
		vehicleExtraData.setIsCurrentlyManual(isCurrentlyManual());
	}

	public void startUp(long newDepartureIndex, long newSidingDepartureTime) {
		startUp(newDepartureIndex, newSidingDepartureTime, false);
	}

	private void startUp(long newDepartureIndex, long newSidingDepartureTime, boolean turnback) {
		vehicleExtraData.closeDoors();
		lastMovementMillis = simulator.getCurrentMillis();

		// Ensure doors are closed before starting up
		if (doorCooldown == 0) {
			departureIndex = newDepartureIndex;
			sidingDepartureTime = newSidingDepartureTime;
			final MovementAuthority authority = simulator.trainSignaling.authorityFor(this);
			// At a short platform the new head can be on the next lap even when the stop was not.
			// Normalize it before computing the next stop, deviation or published target.
			if (turnback) {
				railProgress += vehicleExtraData.getTotalVehicleLength();
				reversed = !reversed;
			}
			if (pathLayout.repeatEndIndex() > 0 && railProgress + SidingCommon.ACCELERATION_DEFAULT >= pathLayout.totalDistance()) {
				final double offset = railProgress - pathLayout.totalDistance();
				railProgress = pathLayout.repeatStartDistance() + offset;
				beginNextLap(authority);
			}
			railProgress += SidingCommon.ACCELERATION_DEFAULT;
			elapsedDwellTime = 0;
			speed = SidingCommon.ACCELERATION_DEFAULT;
			atoOverride = false;
			vehicleExtraData.setSpeedTarget(speed);
			setNextStoppingIndex();
			if (authority != null) {
				vehicleExtraData.setStoppingPoint(Math.min(vehicleExtraData.getStoppingPoint(), authority.reservedRouteLimit()));
			}

			// Calculate deviation speed adjustment
			updateDeviation();
			if (deviation > 0 && nextStoppingIndexAto < pathLayout.path().size() - 1 && siding != null && siding.getDelayedVehicleSpeedIncreasePercentage() > 0) {
				final double endRailProgress = pathLayout.path().get((int) nextStoppingIndexAto).getEndDistance();
				final double distance = endRailProgress - railProgress;
				final double scheduledDuration = getTimeAlongRoute(endRailProgress) - getTimeAlongRoute(railProgress);
				final double expectedDuration = Math.max(1, scheduledDuration - deviation);
				final double averageSpeed = distance / scheduledDuration;
				final double expectedSpeed = distance / expectedDuration;
				deviationSpeedAdjustment = Math.min(expectedSpeed / averageSpeed, siding.getDelayedVehicleSpeedIncreasePercentage() / 100F + 1);
			} else {
				deviationSpeedAdjustment = 1;
			}
		}
	}

	/**
	 * Attempt to dispatch this vehicle from its siding without adding another train to an already
	 * occupied or jammed route. A successful dispatch is written into the current occupancy snapshot
	 * immediately so another siding evaluated later in the same simulation tick can observe it.
	 *
	 * @return whether the vehicle was dispatched
	 */
	public boolean tryStartUp(long newDepartureIndex, long newSidingDepartureTime, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions) {
		if (!tryDepartSiding(newDepartureIndex, newSidingDepartureTime, vehiclePositions)) return false;
		if (vehiclePositions != null && vehiclePositions.size() > 1) {
			writeVehiclePositions(Utilities.getIndexFromConditionalList(pathLayout.path(), railProgress), vehiclePositions.get(1));
		}
		return true;
	}

	// A driver requests departure inside simulate(), which publishes occupancy once at the end
	// of the step. Timetabled dispatch runs afterwards and publishes immediately in tryStartUp().
	private boolean tryDepartSiding(long newDepartureIndex, long newSidingDepartureTime, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions) {
		vehicleExtraData.closeDoors();

		if (isDeploymentBlocked(vehiclePositions)) {
			return false;
		}

		final SidingSignalingPlan plan = siding == null ? null : siding.getSignalingPlan();
		if (plan != null && !plan.canDispatch()) return false;
		if (transportMode == TransportMode.TRAIN && vehicleExtraData.getIsManualAllowed() && (plan == null || vehiclePositions == null)) return false;
		final MovementAuthority authority;
		if (plan != null && plan.routes() != null && vehiclePositions != null) {
			if (doorCooldown > 0 || getIsOnRoute() || transportMode != TransportMode.TRAIN) return false;
			authority = simulator.trainSignaling.beginRun(siding, this);
			final double firstHead = railProgress + SidingCommon.ACCELERATION_DEFAULT;
			authority.requestApproach(firstHead, nextAutomaticStop(0));
			if (authority.reservedRouteLimit() < firstHead) {
				simulator.trainSignaling.endRun(this);
				return false;
			}
		} else {
			authority = null;
		}
		startUp(newDepartureIndex, newSidingDepartureTime);
		if (!getIsOnRoute()) {
			if (authority != null) simulator.trainSignaling.endRun(this);
			return false;
		}
		if (authority != null) authority.reportHeadPosition(railProgress);
		return true;
	}

	private boolean isDeploymentBlocked(@Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions) {
		if (simulator.isRouteJammed(vehicleExtraData.getPreviousRouteId()) ||
				simulator.isRouteJammed(vehicleExtraData.getThisRouteId()) ||
				simulator.isRouteJammed(vehicleExtraData.getNextRouteId())) {
			return true;
		}

		if (vehiclePositions == null || vehiclePositions.size() < 2 || pathLayout.path().isEmpty()) {
			return false;
		}

		final double deploymentProgress = vehicleExtraData.getDefaultPosition() + SidingCommon.ACCELERATION_DEFAULT;
		final int currentIndex = Utilities.getIndexFromConditionalList(pathLayout.path(), deploymentProgress);
		final double deploymentClearance = vehicleExtraData.getTotalVehicleLength() + transportMode.stoppingSpace;
		// Probe without reserving signals. A failed deployment attempt must not leave stale reservations
		// behind; reservations are written when the vehicle actually starts and moves.
		return currentIndex >= 0 && railBlockedDistance(currentIndex, deploymentProgress, deploymentClearance, vehiclePositions, SimpleSignalCheck.PROBE) >= 0;
	}

	void updateRidingEntities(ObjectArrayList<VehicleRidingEntity> vehicleRidingEntities) {
		final ObjectOpenHashSet<UUID> uuidToRemove = new ObjectOpenHashSet<>();
		final ObjectOpenHashSet<VehicleRidingEntity> vehicleRidingEntitiesToAdd = new ObjectOpenHashSet<>();

		vehicleRidingEntities.forEach(vehicleRidingEntity -> {
			uuidToRemove.add(vehicleRidingEntity.uuid);

			if (vehicleRidingEntity.isOnVehicle()) {
				vehicleRidingEntitiesToAdd.add(vehicleRidingEntity);
				simulator.ride(vehicleRidingEntity.uuid, id);
			} else {
				simulator.stopRiding(vehicleRidingEntity.uuid);
			}

			if (vehicleExtraData.getIsManualAllowed() && vehicleRidingEntity.isDriver()) {
				final int powerLevel = vehicleExtraData.getPowerLevel();
				if (vehicleRidingEntity.manualToggleDoors()) {
					if (speed > 0) {
						vehicleExtraData.closeDoors();
					} else {
						vehicleExtraData.toggleDoors();
					}
				}

				if (vehicleRidingEntity.manualToggleAto()) {
					atoOverride = speed > 0 && !atoOverride;
				}

				if (vehicleRidingEntity.manualAccelerate()) {
					vehicleExtraData.setPowerLevel(Math.min(powerLevel + 1, MAX_POWER_LEVEL));
					atoOverride = false;
				} else if (vehicleRidingEntity.manualBrake()) {
					vehicleExtraData.setPowerLevel(Math.max(powerLevel - 1, -MAX_POWER_LEVEL - 1));
					atoOverride = false;
				}
			}
		});

		vehicleExtraData.removeRidingEntitiesIf(vehicleRidingEntity -> uuidToRemove.contains(vehicleRidingEntity.uuid));
		vehicleExtraData.addRidingEntities(vehicleRidingEntitiesToAdd);
	}

	long getSidingDepartureTime() {
		return sidingDepartureTime;
	}

	VehicleExtraData copyForClient(int pathUpdateIndex) {
		// The public factory can also produce a parked train with a single fallback rail and no end marker.
		if (transportMode != TransportMode.TRAIN || pathLayout.repeatEndIndex() == 0 || pathLayout.repeatEndIndex() >= pathLayout.path().size()) {
			return vehicleExtraData.copy(pathUpdateIndex);
		}

		// On the first approach the tail runs along the feeder. Later it comes from the previous lap.
		final double restart = pathLayout.repeatStartDistance();
		final boolean tailOnPreviousLap = completedLaps > 0 && railProgress - vehicleExtraData.getTotalVehicleLength() <= restart;
		return vehicleExtraData.copyRepeatingTrainPath(pathUpdateIndex, tailOnPreviousLap);
	}

	long completedLaps() {
		return completedLaps;
	}

	double headPosition() {
		return railProgress;
	}

	double speedMetersPerMillisecond() {
		return speed;
	}

	private void beginNextLap(@Nullable MovementAuthority authority) {
		completedLaps++;
		if (authority != null) authority.beginNextLap();
	}

	private void simulateInDepot(@Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions) {
		resetInDepot();
		completedLaps = 0;
		assignedSlot = null;
		nextStoppingIndexAto = 0;
		nextStoppingIndexManual = 0;
		sidingDepartureTime = -1;

		if (isCurrentlyManual() && vehicleExtraData.getPowerLevel() > 0) {
			if (transportMode == TransportMode.TRAIN) {
				tryDepartSiding(-1, simulator.getCurrentMillis(), vehiclePositions);
			} else {
				startUp(-1, simulator.getCurrentMillis());
			}
		}
	}

	private void simulateStopped(long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions,
	                             int currentIndex, @Nullable MovementAuthority authority, boolean holdDoors) {
		final PathData pathData = Utilities.getElement(pathLayout.path(), currentIndex);
		if (pathData == null) {
			return;
		}

		vehicleExtraData.setStoppingPoint(railProgress);
		stoppingCooldown = 0;

		final boolean manual = isCurrentlyManual();
		if (manual) {
			lastMovementMillis = simulator.getCurrentMillis();
			if (vehicleExtraData.getPowerLevel() <= 0) return;
		}
		final boolean atBoundary = railProgress == pathData.getStartDistance();
		final PathData incoming = atBoundary ? Utilities.getElement(pathLayout.path(), currentIndex - 1) : null;
		final long totalDwellMillis = incoming == null ? 0 : incoming.getDwellTime();
		// A driver can open the doors anywhere. While open, doorCooldown is renewed every step.
		// Check authority before commanding closure, then recheck once closing is complete.
		final boolean canRequestMovement = !holdDoors && (doorCooldown == 0 || vehicleExtraData.getDoorMultiplier() > 0);
		final boolean atScheduledStop = totalDwellMillis != 0 && currentIndex - 1 == nextStoppingIndexAto;
		if (authority != null && !atScheduledStop) {
			if (canRequestMovement && vehiclePositions != null) {
				final double firstHead = railProgress + SidingCommon.ACCELERATION_DEFAULT;
				if (authorizedHeadPosition(authority, currentIndex, vehiclePositions, firstHead) >= firstHead) startUp(departureIndex, sidingDepartureTime);
			}
			return;
		}
		if (!atBoundary) {
			if (railBlockedDistance(currentIndex, railProgress, 0, vehiclePositions, SimpleSignalCheck.PRE_RESERVE) < 0) {
				startUp(departureIndex, sidingDepartureTime);
			}
			return;
		}

		// The end marker describes the stop, but the clearance check starts on the next real rail.
		final int outgoingIndex = pathLayout.pathIndex(currentIndex);
		final PathData outgoing = pathLayout.path().get(outgoingIndex);
		final boolean turnback = incoming != null && incoming.isOppositeRail(outgoing);
		final long doorCloseTime = Math.max(totalDwellMillis / 2, totalDwellMillis - DOOR_MOVE_TIME - DOOR_DELAY);

		if (!manual && totalDwellMillis > 0 && elapsedDwellTime >= DOOR_DELAY && elapsedDwellTime < doorCloseTime) {
			vehicleExtraData.openDoors();
			lastMovementMillis = simulator.getCurrentMillis();
		} else if (manual || elapsedDwellTime >= doorCloseTime) {
			if (authority != null) {
				if (canRequestMovement && vehiclePositions != null && tryAuthorizeDeparture(authority, currentIndex, turnback, vehiclePositions)) {
					// ATO may take over while a driver's authorized departure is closing the doors.
					// Keep the dwell in its closing phase until startUp actually moves the train.
					if (manual) elapsedDwellTime = doorCloseTime;
					startUp(departureIndex, sidingDepartureTime, turnback);
				}
			} else {
				final double departureHead = outgoing.getStartDistance() + (turnback ? vehicleExtraData.getTotalVehicleLength() : 0);
				if (railBlockedDistance(outgoingIndex, departureHead, 0, vehiclePositions, SimpleSignalCheck.PRE_RESERVE) < 0) {
					startUp(departureIndex, sidingDepartureTime, turnback);
				}
			}
		}
		if (!manual && (authority == null || speed == 0)) advanceDwellTime(millisElapsed, totalDwellMillis, doorCloseTime);
	}

	private void advanceDwellTime(long millisElapsed, long totalDwellMillis, long doorCloseTime) {
		final long deviationAdjustment;
		if (siding != null && elapsedDwellTime >= DOOR_DELAY + DOOR_MOVE_TIME && elapsedDwellTime < doorCloseTime && deviation != 0) {
			if (deviation > 0) {
				// If delayed
				deviationAdjustment = Math.min(deviation, (doorCloseTime - elapsedDwellTime) * siding.getDelayedVehicleReduceDwellTimePercentage() / 100);
				deviation = 0;
			} else {
				// If early
				deviationAdjustment = siding.getEarlyVehicleIncreaseDwellTime() ? Math.max(deviation, -millisElapsed) : 0;
				deviation -= deviationAdjustment;
			}
		} else {
			deviationAdjustment = 0;
		}

		elapsedDwellTime = Math.min(elapsedDwellTime + millisElapsed + deviationAdjustment, totalDwellMillis);
	}

	private double nextAutomaticStop(int fromIndex) {
		final var path = pathLayout.path();
		if (pathLayout.repeatEndIndex() > 0) {
			final int limit = pathLayout.endOfSinglePass(fromIndex);
			for (int index = fromIndex; index < limit; index++) {
				if (path.get(pathLayout.pathIndex(index)).getDwellTime() > 0) return pathLayout.railEndDistance(index, 0);
			}
			return Double.POSITIVE_INFINITY;
		}
		for (int index = fromIndex; index < path.size() - 1; index++) {
			final PathData section = path.get(index);
			if (section.getDwellTime() > 0 || section.isOppositeRail(path.get(index + 1))) return section.getEndDistance();
		}
		return depotStoppingPoint();
	}

	private boolean tryAuthorizeDeparture(MovementAuthority authority, int currentIndex, boolean turnback, ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> positions) {
		final double required = turnback ? authority.requiredTurnbackPosition(currentIndex) : authority.requiredDeparturePosition(railProgress);
		final double followingLimit = followingLimit(currentIndex, required, positions);
		final double nextStop = nextAutomaticStop(currentIndex);
		return turnback ? authority.tryTurnback(currentIndex, nextStop, followingLimit) :
				authority.tryDeparture(railProgress, nextStop, followingLimit);
	}

	private double authorizedHeadPosition(MovementAuthority authority, int currentIndex, ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> positions, double lookAhead) {
		final double plannedStop = nextPlannedStop();
		final double stop = Double.isInfinite(plannedStop) && !isCurrentlyManual() ? nextAutomaticStop(currentIndex) : plannedStop;
		authority.requestApproach(lookAhead, stop);
		final double routeLimit = Math.min(stop, authority.reservedRouteLimit());
		return Math.min(routeLimit, followingLimit(currentIndex, routeLimit, positions));
	}

	// Both occupancy frames, measured from the query start on this rail in the direction of travel. Infinity if clear.
	private double distanceToNearestOtherTrainOnRail(PathData section, double from, double to, ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> positions) {
		final DoubleDoubleImmutablePair bounds = getBlockedBounds(section, from, to);
		double closest = Double.POSITIVE_INFINITY;
		for (final var frame : positions) {
			final VehiclePosition occupancy = Data.tryGet(frame, section.getOrderedPosition1(), section.getOrderedPosition2());
			if (occupancy == null) continue;
			final double overlap = occupancy.getClosestOverlap(bounds.leftDouble(), bounds.rightDouble(), section.reversePositions, id);
			if (overlap >= 0) closest = Math.min(closest, overlap);
		}
		return closest;
	}

	// Include the gap beyond the requested head limit, even if it crosses a signal or short rail.
	private double followingLimit(int currentIndex, double headLimit, ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> positions) {
		final double gap = transportMode.stoppingSpace;
		double limit = Double.POSITIVE_INFINITY;
		final int size = pathLayout.physicalRailCount();
		final boolean repeat = pathLayout.repeatEndIndex() > 0 && simulator.trainSignaling.authorityFor(this) != null;
		final double length = repeat ? pathLayout.repeatLength() : 0;
		for (int i = currentIndex; i < (repeat ? size + pathLayout.railsPerLap() : size); i++) {
			final double offset = i >= size ? length : 0;
			final PathData section = pathLayout.path().get(pathLayout.pathIndex(i));
			final double start = Math.max(railProgress, section.getStartDistance() + offset);
			final double end = Math.min(headLimit, limit) + gap;
			if (start >= end) break;
			final double overlap = distanceToNearestOtherTrainOnRail(section, start - offset, end - offset, positions);
			limit = Math.min(limit, Math.max(railProgress, start + overlap - gap));
		}
		return limit;
	}

	// Pure query: a held entry can hide a closer train-spacing constraint, even during cooldown.
	private double limitByActiveRoutes(ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> positions,
	                                   int currentIndex, double plannedStop, double brakingDistance, long millisElapsed) {
		// advanceMotion uses the updated speed for the entire step.
		final double targetBound = isCurrentlyManual() ? vehicleExtraData.getMaxManualSpeed() :
				pathLayout.path().get(currentIndex).getSpeedLimitMetersPerMillisecond() * deviationSpeedAdjustment;
		final double stepBound = Math.max(Math.max(speed, SidingCommon.ACCELERATION_DEFAULT), targetBound) * millisElapsed;
		final double gap = transportMode.stoppingSpace;
		final double searchEnd = Math.min(plannedStop, railProgress + Math.max(brakingDistance, stepBound)) + gap;
		final int size = pathLayout.physicalRailCount();
		for (int i = currentIndex; i < size; i++) {
			final PathData section = pathLayout.path().get(i);
			final double start = Math.max(railProgress, section.getStartDistance());
			if (start >= searchEnd) break;
			if (section.getRail().isPathProtected()) {
				final double entryLimit = Math.min(plannedStop, start);
				return Math.min(entryLimit, followingLimit(i, Math.min(searchEnd - gap, entryLimit), positions));
			}
		}
		return plannedStop;
	}

	// Both the swept interval during a step and the live edit check must include the previous lap's tail.
	void forEachSimpleTrainRail(double previousHead, double end, Consumer<Rail> consumer) {
		double start = Math.max(0, previousHead - vehicleExtraData.getTotalVehicleLength());
		if (completedLaps > 0) {
			final double restart = pathLayout.repeatStartDistance();
			final double lap = pathLayout.repeatLength();
			if (railProgress < previousHead) start -= lap;
			if (start < restart) {
				forEachRailBetween(Math.max(restart, start + lap), pathLayout.totalDistance(), consumer);
				start = restart;
			}
		}
		forEachRailBetween(start, Math.max(railProgress, end), consumer);
	}

	private void forEachRailBetween(double start, double end, Consumer<Rail> consumer) {
		final int first = Math.max(0, Utilities.getIndexFromConditionalList(pathLayout.path(), start));
		for (int i = first; i < pathLayout.physicalRailCount(); i++) {
			final PathData section = pathLayout.path().get(i);
			if (section.getStartDistance() >= end) break;
			if (section.getEndDistance() > start) consumer.accept(section.getRail());
		}
	}

	double simpleTrainBrakingLimit() {
		return Math.min(railProgress + safeStoppingDistance(), vehicleExtraData.getStoppingPoint());
	}

	void collectSimpleTrainRailsForEdit(Set<Rail> protectedRails) {
		// A cached target can suppress new signal checks until the cooldown expires.
		final double limit = stoppingCooldown > 0 ? vehicleExtraData.getStoppingPoint() : simpleTrainBrakingLimit();
		forEachSimpleTrainRail(railProgress, limit, protectedRails::add);
	}

	private double safeStoppingDistance() {
		return 0.5 * speed * speed / vehicleExtraData.getDeceleration() * (isCurrentlyManual() ? POWER_LEVEL_RATIO : 1);
	}

	private void simulateMoving(long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions,
	                            int currentIndex, @Nullable MovementAuthority authority) {
		final double stoppingPoint;
		final double speedTarget;
		final int powerLevel;

		lastMovementMillis = simulator.getCurrentMillis();
		final double safeStoppingDistance = safeStoppingDistance(); // when on manual mode, check for blocked rails on the lowest deceleration (B1)
		final double hardStoppingDistance = 0.5 * speed * speed / (SidingCommon.MAX_ACCELERATION * 2);

		// Set the stopping point
		if (transportMode.continuousMovement) {
			stoppingPoint = Double.MAX_VALUE;
			if (pathLayout.path().get(currentIndex).getDwellTime() > 0) {
				vehicleExtraData.openDoors();
			} else {
				vehicleExtraData.closeDoors();
			}
		} else if (authority != null) {
			// The acceleration allowance advances requests only. It is not part of the braking curve.
			final double lookAhead = railProgress + safeStoppingDistance + speed * ROUTE_LOOKAHEAD_MILLIS +
					0.5 * vehicleExtraData.getAcceleration() * ROUTE_LOOKAHEAD_MILLIS * ROUTE_LOOKAHEAD_MILLIS;
			stoppingPoint = vehiclePositions == null ? railProgress : authorizedHeadPosition(authority, currentIndex, vehiclePositions, lookAhead);
		} else {
			stoppingPoint = updateSimpleSignalStoppingPoint(currentIndex, safeStoppingDistance, millisElapsed, vehiclePositions);
		}

		// Set the power level and speed target
		if (stoppingPoint - railProgress < (isCurrentlyManual() ? hardStoppingDistance : safeStoppingDistance)) {
			// If blocked ahead, slow down (using normal deceleration for automatic and emergency brake for manual)
			speedTarget = -1;
			powerLevel = Math.min(vehicleExtraData.getPowerLevel(), isCurrentlyManual() && hardStoppingDistance > 2 ? -MAX_POWER_LEVEL - 1 : -POWER_LEVEL_RATIO);
			atoOverride = true;
		} else {
			if (isCurrentlyManual()) {
				if (speed > vehicleExtraData.getMaxManualSpeed()) {
					// Slow down if above the max manual speed
					speedTarget = vehicleExtraData.getMaxManualSpeed();
					powerLevel = -POWER_LEVEL_RATIO;
				} else {
					powerLevel = vehicleExtraData.getPowerLevel();
					speedTarget = powerLevel > 0 ? vehicleExtraData.getMaxManualSpeed() : (powerLevel < 0 ? 0 : speed);
				}
			} else {
				final double upcomingSlowerSpeed = Siding.getUpcomingSlowerSpeed(pathLayout.path(), currentIndex, railProgress, speed,
						vehicleExtraData.getDeceleration(), transportMode == TransportMode.TRAIN && pathLayout.repeatEndIndex() > 0 ? pathLayout : null);
				if (upcomingSlowerSpeed >= 0 && upcomingSlowerSpeed < speed) {
					speedTarget = upcomingSlowerSpeed * deviationSpeedAdjustment;
					powerLevel = -POWER_LEVEL_RATIO;
				} else {
					speedTarget = pathLayout.path().get(currentIndex).getSpeedLimitMetersPerMillisecond() * deviationSpeedAdjustment;
					powerLevel = Double.compare(speedTarget, speed) * POWER_LEVEL_RATIO;
				}
			}
		}

		// Sync to the client
		vehicleExtraData.setStoppingPoint(stoppingPoint);
		vehicleExtraData.setSpeedTarget(speedTarget);
		vehicleExtraData.setPowerLevel(powerLevel);

		final double previousHead = railProgress;
		if (advanceMotion(millisElapsed)) {
			updateDeviation();
			atoOverride = false;
			vehicleExtraData.setPowerLevel(Math.min(vehicleExtraData.getPowerLevel(), -1));
		}
		// A stop exactly on the seam belongs to the old lap until startUp.
		if (pathLayout.repeatEndIndex() > 0 && previousHead < pathLayout.totalDistance() &&
				(railProgress < previousHead || railProgress > pathLayout.totalDistance()) && getIsOnRoute()) {
			// advanceMotion wraps in motion but can also stop just beyond the seam.
			final double lap = pathLayout.repeatLength();
			if (railProgress > pathLayout.totalDistance()) railProgress -= lap;
			beginNextLap(authority);
			if (authority != null) {
				final double target = vehicleExtraData.getStoppingPoint() - lap;
				setNextStoppingIndex();
				vehicleExtraData.setStoppingPoint(Math.min(target, vehicleExtraData.getStoppingPoint()));
			}
		}
	}

	private double updateSimpleSignalStoppingPoint(int currentIndex, double brakingDistance, long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> positions) {
		// Simple trains stop at the seam and check the next lap's first rail before restarting.
		final double nextStop = nextPlannedStop();
		final double plannedStop = Double.isInfinite(nextStop) ? pathLayout.totalDistance() : nextStop;
		// Cached simple signals never override a newly active PBS route.
		final double limit = positions != null && simulator.trainSignaling.hasActiveRuns() ?
				limitByActiveRoutes(positions, currentIndex, plannedStop, brakingDistance, millisElapsed) : plannedStop;
		if (stoppingCooldown > 0) return Math.min(vehicleExtraData.getStoppingPoint(), limit);

		final double blockedDistance = railBlockedDistance(currentIndex, railProgress, brakingDistance, positions, SimpleSignalCheck.PRE_RESERVE);
		if (blockedDistance < 0) return limit;
		stoppingCooldown = 1000;
		return Math.min(railProgress + blockedDistance, limit);
	}

	// A repeating path may have no remaining stop on this lap. Each signaling system handles that case.
	private double nextPlannedStop() {
		final PathData pathDataAto = Utilities.getElement(pathLayout.path(), (int) nextStoppingIndexAto);
		if (pathDataAto != null && railProgress > pathDataAto.getEndDistance()) setNextStoppingIndex();
		final boolean manual = isCurrentlyManual();
		final int nextStop = (int) (manual ? nextStoppingIndexManual : nextStoppingIndexAto);
		if (nextStop < pathLayout.path().size() - 1) {
			return pathLayout.path().get(nextStop).getEndDistance();
		}
		return pathLayout.repeatEndIndex() == 0 ? depotStoppingPoint() : Double.POSITIVE_INFINITY;
	}

	private boolean isCurrentlyManual() {
		return !atoOverride && manualCooldown > 0;
	}

	private void setNextStoppingIndex() {
		nextStoppingIndexAto = pathLayout.path().size() - 1;
		nextStoppingIndexManual = nextStoppingIndexAto;
		vehicleExtraData.setStoppingPoint(pathLayout.totalDistance());
		for (int i = Utilities.getIndexFromConditionalList(pathLayout.path(), railProgress); i < pathLayout.path().size(); i++) {
			final PathData pathData = pathLayout.path().get(i);
			if (pathData.getDwellTime() > 0) {
				if (vehicleExtraData.getIsManualAllowed()) {
					nextStoppingIndexAto = Math.min(nextStoppingIndexAto, i);
					// At the seam the next real rail is the first rail of the repeated path.
					final int next = pathLayout.pathIndex(i + 1);
					if (next < pathLayout.path().size() && pathLayout.path().get(next).isOppositeRail(pathData)) {
						nextStoppingIndexManual = i;
						vehicleExtraData.setStoppingPoint(pathData.getEndDistance());
						break;
					}
				} else {
					nextStoppingIndexAto = i;
					nextStoppingIndexManual = i;
					vehicleExtraData.setStoppingPoint(pathData.getEndDistance());
					break;
				}
			}
		}
	}

	/**
	 * Indicate which portions of each path segment are occupied by this vehicle. Also check if the vehicle needs to send a socket update:
	 * <ul>
	 * <li>Entered a client's view radius</li>
	 * <li>Left a client's view radius</li>
	 * <li>Started moving</li>
	 * <li>New stopping index or blocked rail</li>
	 * </ul>
	 */
	private void writeVehiclePositions(int currentIndex, Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>> vehiclePositions) {
		writeVehiclePositions(currentIndex, vehiclePositions, false);
	}

	private void writeVehiclePositions(int currentIndex, Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>> vehiclePositions, boolean crossedSeam) {
		writeVehiclePositions(currentIndex, vehiclePositions, crossedSeam, false);
	}

	void previewPositions(Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>> positions) {
		writeVehiclePositions(Utilities.getIndexFromConditionalList(pathLayout.path(), railProgress), positions, false, true);
	}

	private void writeVehiclePositions(int currentIndex, Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>> vehiclePositions, boolean crossedSeam, boolean preview) {
		final MovementAuthority authority = simulator.trainSignaling.authorityFor(this);
		final @Nullable Position[] minMaxPositions = {null, null};
		int index = currentIndex;

		final boolean repeat = pathLayout.repeatEndIndex() > 0;
		long ordinal = index + completedLaps * pathLayout.railsPerLap();
		double localHead = railProgress;
		// The end marker itself has no physical extent.
		if (repeat && index == pathLayout.repeatEndIndex()) {
			ordinal--;
			index--;
		}
		while (ordinal >= 0) {
			final PathData pathData = pathLayout.path().get(index);
			final Position position1 = pathData.getOrderedPosition1();
			final Position position2 = pathData.getOrderedPosition2();
			minMaxPositions[0] = Position.getMin(minMaxPositions[0], Position.getMin(position1, position2));
			minMaxPositions[1] = Position.getMax(minMaxPositions[1], Position.getMax(position1, position2));

			if (localHead - vehicleExtraData.getTotalVehicleLength() > pathData.getEndDistance()) {
				break;
			}

			if (!transportMode.continuousMovement) {
				// Dropping even a partial centimeter at a signal would move a follower's target past the real tail gap.
				final TrainSignaling.RouteLockUse use = authority == null ? null : authority.sharedUseAt(ordinal);
				final double tolerance = use == null && !preview ? 0.01 : 0;
				final DoubleDoubleImmutablePair blockedBounds = getBlockedBounds(pathData, localHead - vehicleExtraData.getTotalVehicleLength(), localHead - tolerance);
				if (blockedBounds.rightDouble() - blockedBounds.leftDouble() > tolerance) {
					// Include index 0 so a vehicle that has just left the siding reserves its first segment.
					if (getIsOnRoute()) {
						Data.put(vehiclePositions, position1, position2, vehiclePosition -> {
							final VehiclePosition newVehiclePosition = vehiclePosition == null ? new VehiclePosition() : vehiclePosition;
							newVehiclePosition.addSegment(blockedBounds.leftDouble(), blockedBounds.rightDouble(), id, use);
							return newVehiclePosition;
						}, Object2ObjectAVLTreeMap::new);
						if (authority == null && !preview) {
							pathData.isSignalBlocked(id, Rail.BlockReservation.CURRENTLY_RESERVE);
						}
					}
				}
			}

			ordinal--;
			if (repeat && index == pathLayout.repeatStartIndex() && ordinal >= pathLayout.repeatStartIndex()) {
				localHead += pathLayout.repeatLength();
				index = pathLayout.repeatEndIndex() - 1;
			} else index--;
		}

		if (!preview && siding != null) {
			if (siding.getArea() != null) {
				// Snapshot this step before updating the platform info, rider list and manual status.
				final boolean needsUpdate = vehicleExtraData.checkForUpdate() || crossedSeam;
				// TODO for continuous movement, maybe only send the path once rather than sending the entire path for each vehicle
				final int pathUpdateIndex = transportMode.continuousMovement ? 0 : Math.max(0, index + 1);
				simulator.clients.forEach(client -> {
					final Position position = client.getPosition();
					final double updateRadius = client.getUpdateRadius();
					if ((minMaxPositions[0] == null || minMaxPositions[1] == null) ? siding.getArea().inArea(position, updateRadius) : Utilities.isBetween(position, minMaxPositions[0], minMaxPositions[1], updateRadius) || !closeToDepot() && vehicleExtraData.hasRidingEntity(client.uuid)) {
						client.update(this, needsUpdate, pathUpdateIndex);
					}
				});
			}

			vehicleExtraData.setRoutePlatformInfo(siding.getArea(), currentIndex);
		}
	}

	private enum SimpleSignalCheck { PROBE, PRE_RESERVE, EXIT_CLEARANCE }

	/**
	 * Checks if the rails ahead are clear up to a certain point (in terms of other vehicles or signals).
	 *
	 * @return the distance until the rail is blocked or -1 if there is nothing in front
	 */
	private double railBlockedDistance(int currentIndex, double checkRailProgress, double checkDistance, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, SimpleSignalCheck check) {
		// startUp moves the head a small distance, even before the next moving step.
		if (checkDistance == 0 && checkRailProgress == railProgress && vehiclePositions != null && simulator.trainSignaling.hasActiveRuns()) {
			final double startHead = railProgress + SidingCommon.ACCELERATION_DEFAULT;
			if (limitByActiveRoutes(vehiclePositions, currentIndex, startHead, SidingCommon.ACCELERATION_DEFAULT, 0) < startHead) return 0;
		}
		final int end = pathLayout.physicalRailCount();
		// Only the read-only clearance probe extends across the seam. Never reserve the next lap here.
		final int limit = check == SimpleSignalCheck.EXIT_CLEARANCE ? pathLayout.endOfSinglePass(currentIndex) : end;
		for (int i = currentIndex; vehiclePositions != null && i < limit; i++) {
			final int index = pathLayout.pathIndex(i);
			final PathData pathData = pathLayout.path().get(index);
			final double start = i < end ? checkRailProgress : checkRailProgress - pathLayout.repeatLength();
			final double checkEnd = start + checkDistance + transportMode.stoppingSpace;
			if (pathData.getStartDistance() >= checkEnd) break;

			final double blockedStartOffset = Math.max(0, pathData.getStartDistance() - start);
			if (check == SimpleSignalCheck.EXIT_CLEARANCE) {
				// A lock exactly one train length away is acceptable, but must not hide a closer tail.
				if (blockedStartOffset < checkDistance && pathData.isSignalBlocked(id, Rail.BlockReservation.DO_NOT_RESERVE)) return blockedStartOffset;
			} else if (checkAndBlockSignal(index, vehiclePositions, check == SimpleSignalCheck.PRE_RESERVE)) {
				return blockedStartOffset;
			}

			if (Utilities.isIntersecting(pathData.getStartDistance(), pathData.getEndDistance(), start, checkEnd)) {
				final double closestOverlap = distanceToNearestOtherTrainOnRail(pathData, start, checkEnd, vehiclePositions);
				if (Double.isFinite(closestOverlap)) return Math.max(0, blockedStartOffset + closestOverlap - transportMode.stoppingSpace);
			}
		}
		return -1;
	}

	private boolean checkAndBlockSignal(int currentIndex, ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, boolean reserveRail) {
		final PathData entry = pathLayout.path().get(currentIndex);
		if (entry.getRail().isPathProtected()) return true;
		if (!entry.getRail().hasSignalColors()) return false;

		// Compare with the entry's original colors. A red/blue overlap does not extend red through blue.
		final int limit = pathLayout.endOfSinglePass(currentIndex);
		for (int i = currentIndex + 1; i < limit; i++) {
			final int index = pathLayout.pathIndex(i);
			final PathData exit = pathLayout.path().get(index);
			if (!entry.getRail().sharesSignalColorWith(exit.getRail())) {
				final double length = vehicleExtraData.getTotalVehicleLength();
				final double clearance = railBlockedDistance(index, exit.getStartDistance(), length, vehiclePositions, SimpleSignalCheck.EXIT_CLEARANCE);
				if (clearance >= 0 && clearance < length) return true;
				break;
			}
		}
		// Even a terminal block or a uniformly colored circuit must respect the current reservation.
		return entry.isSignalBlocked(id, reserveRail ? Rail.BlockReservation.PRE_RESERVE : Rail.BlockReservation.DO_NOT_RESERVE);
	}

	private long getTimeAlongRoute(double checkRailProgress) {
		// Subtract 1 from railProgress for rounding errors
		return siding == null ? 0 : (long) Math.floor(siding.getTimeAlongRoute(checkRailProgress - (speed == 0 ? 1 : 0)) + elapsedDwellTime);
	}

	private void updateDeviation() {
		deviation = transportMode.continuousMovement || siding == null ? 0 : Utilities.circularDifference(simulator.getCurrentMillis() - sidingDepartureTime, getTimeAlongRoute(railProgress), siding.getRepeatInterval(MILLIS_PER_DAY));
	}

	private static DoubleDoubleImmutablePair getBlockedBounds(PathData pathData, double lowerRailProgress, double upperRailProgress) {
		final double distanceFromStart = Utilities.clampSafe(lowerRailProgress, pathData.getStartDistance(), pathData.getEndDistance()) - pathData.getStartDistance();
		final double distanceToEnd = pathData.getEndDistance() - Utilities.clampSafe(upperRailProgress, pathData.getStartDistance(), pathData.getEndDistance());
		return new DoubleDoubleImmutablePair(pathData.reversePositions ? distanceToEnd : distanceFromStart, pathData.getEndDistance() - pathData.getStartDistance() - (pathData.reversePositions ? distanceFromStart : distanceToEnd));
	}
}
