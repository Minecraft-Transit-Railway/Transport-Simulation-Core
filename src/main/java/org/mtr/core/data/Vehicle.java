package org.mtr.core.data;

import it.unimi.dsi.fastutil.booleans.BooleanBooleanImmutablePair;
import it.unimi.dsi.fastutil.doubles.DoubleDoubleImmutablePair;
import it.unimi.dsi.fastutil.ints.IntAVLTreeSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongObjectImmutablePair;
import it.unimi.dsi.fastutil.objects.*;
import org.jspecify.annotations.Nullable;
import org.mtr.core.generated.data.VehicleSchema;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Utilities;

import java.util.UUID;

/**
 * A simulator vehicle. Each tick resolves signals, dispatch, dwell and driver input before
 * publishing motion controls for client replay. See {@link VehicleCommon} for shared physics.
 */
public class Vehicle extends VehicleSchema {

	/**
	 * The amount of time to check for a blocked status again after detecting a blocked status.
	 */
	private long stoppingCooldown;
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
	@Nullable
	private final Siding siding;

	/** Runtime occupancy by car. Restored from the home passengers after all sidings are initialized. */
	public final ObjectImmutableList<ObjectArraySet<Passenger>> passengers = new ObjectImmutableList<>(
		vehicleExtraData.immutableVehicleCars.stream().map(car -> new ObjectArraySet<Passenger>()).toList()
	);

	private static final int DOOR_DELAY = 1000;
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
		writeVehiclePositions(Utilities.getIndexFromConditionalList(vehicleExtraData.immutablePath, railProgress), vehiclePositions);
	}

	public void simulate(long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, @Nullable Long2ObjectOpenHashMap<LongObjectImmutablePair<Vehicle>> vehicleTimesAlongRoute) {
		final double previousHead = railProgress;
		final int currentIndex;
		final BooleanBooleanImmutablePair containsDriverAndDoorOverride = vehicleExtraData.containsDriverAndDoorOverride();
		manualCooldown = vehicleExtraData.getIsManualAllowed() && containsDriverAndDoorOverride.leftBoolean() ? vehicleExtraData.getManualToAutomaticTime() : Math.max(0, manualCooldown - millisElapsed);
		doorCooldown = vehicleExtraData.getDoorMultiplier() > 0 || containsDriverAndDoorOverride.rightBoolean() ? DOOR_MOVE_TIME + DOOR_DELAY : Math.max(0, doorCooldown - millisElapsed);

		if (!getIsOnRoute()) {
			currentIndex = 0;
			simulateInDepot();
		} else if (hasReachedDepot()) {
			currentIndex = 0;
			vehicleExtraData.setPowerLevel(Math.min(vehicleExtraData.getPowerLevel(), -1));
			passengers.forEach(ObjectArraySet::clear);
			simulateInDepot();
		} else {
			currentIndex = Utilities.getIndexFromConditionalList(vehicleExtraData.immutablePath, railProgress);
			if (speed <= 0) {
				// If the vehicle is stopped (at a platform or waiting for a signal)
				speed = 0;
				simulateStopped(millisElapsed, vehiclePositions, currentIndex);
			} else {
				// If the vehicle is moving normally
				simulateMoving(millisElapsed, vehiclePositions, currentIndex);
			}
		}

		stoppingCooldown = Math.max(0, stoppingCooldown - millisElapsed);

		if (vehiclePositions != null && vehiclePositions.size() > 1) {
			if (getIsOnRoute() && !transportMode.continuousMovement) {
				simulator.trainSignaling.protectSimpleTrain(vehicleExtraData, previousHead, railProgress, safeStoppingDistance());
			}
			writeVehiclePositions(currentIndex, vehiclePositions.get(1));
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
		vehicleExtraData.closeDoors();
		lastMovementMillis = simulator.getCurrentMillis();

		// Ensure doors are closed before starting up
		if (doorCooldown == 0) {
			departureIndex = newDepartureIndex;
			sidingDepartureTime = newSidingDepartureTime;
			railProgress += SidingCommon.ACCELERATION_DEFAULT;
			elapsedDwellTime = 0;
			speed = SidingCommon.ACCELERATION_DEFAULT;
			atoOverride = false;
			vehicleExtraData.setSpeedTarget(speed);
			setNextStoppingIndex();

			// Calculate deviation speed adjustment
			updateDeviation();
			if (deviation > 0 && nextStoppingIndexAto < vehicleExtraData.immutablePath.size() - 1 && siding != null && siding.getDelayedVehicleSpeedIncreasePercentage() > 0) {
				final double endRailProgress = vehicleExtraData.immutablePath.get((int) nextStoppingIndexAto).getEndDistance();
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
		vehicleExtraData.closeDoors();

		if (isDeploymentBlocked(vehiclePositions)) {
			return false;
		}

		startUp(newDepartureIndex, newSidingDepartureTime);
		if (!getIsOnRoute()) {
			return false;
		}

		if (vehiclePositions != null && vehiclePositions.size() > 1) {
			writeVehiclePositions(Utilities.getIndexFromConditionalList(vehicleExtraData.immutablePath, railProgress), vehiclePositions.get(1));
		}
		return true;
	}

	private boolean isDeploymentBlocked(@Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions) {
		if (simulator.isRouteJammed(vehicleExtraData.getPreviousRouteId()) ||
				simulator.isRouteJammed(vehicleExtraData.getThisRouteId()) ||
				simulator.isRouteJammed(vehicleExtraData.getNextRouteId())) {
			return true;
		}

		if (vehiclePositions == null || vehiclePositions.size() < 2 || vehicleExtraData.immutablePath.isEmpty()) {
			return false;
		}

		final double deploymentProgress = vehicleExtraData.getDefaultPosition() + SidingCommon.ACCELERATION_DEFAULT;
		final int currentIndex = Utilities.getIndexFromConditionalList(vehicleExtraData.immutablePath, deploymentProgress);
		final double deploymentClearance = vehicleExtraData.getTotalVehicleLength() + transportMode.stoppingSpace;
		// Probe without reserving signals. A failed deployment attempt must not leave stale reservations
		// behind; reservations are written when the vehicle actually starts and moves.
		return currentIndex >= 0 && railBlockedDistance(currentIndex, deploymentProgress, deploymentClearance, vehiclePositions, false, false) >= 0;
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

	private void simulateInDepot() {
		resetInDepot();
		nextStoppingIndexAto = 0;
		nextStoppingIndexManual = 0;
		sidingDepartureTime = -1;

		if (isCurrentlyManual() && vehicleExtraData.getPowerLevel() > 0) {
			startUp(-1, simulator.getCurrentMillis());
		}
	}

	private void simulateStopped(long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, int currentIndex) {
		final PathData pathData = Utilities.getElement(vehicleExtraData.immutablePath, currentIndex);
		if (pathData == null) {
			return;
		}

		vehicleExtraData.setStoppingPoint(railProgress);
		stoppingCooldown = 0;

		if (isCurrentlyManual()) {
			lastMovementMillis = simulator.getCurrentMillis();
			if (railProgress == pathData.getStartDistance()) {
				// Stopped behind a node
				final PathData currentPathData = Utilities.getElement(vehicleExtraData.immutablePath, currentIndex - 1);
				final PathData nextPathData = Utilities.getElement(vehicleExtraData.immutablePath, vehicleExtraData.getRepeatIndex2() > 0 && currentIndex >= vehicleExtraData.getRepeatIndex2() ? vehicleExtraData.getRepeatIndex1() : currentIndex);
				final boolean isOpposite = currentPathData != null && nextPathData != null && currentPathData.isOppositeRail(nextPathData);
				final double nextStartDistance = nextPathData == null ? 0 : nextPathData.getStartDistance() + (isOpposite ? vehicleExtraData.getTotalVehicleLength() : 0);

				if (vehicleExtraData.getPowerLevel() > 0 && railBlockedDistance(currentIndex, nextStartDistance, 0, vehiclePositions, true, false) < 0) {
					if (doorCooldown == 0) {
						railProgress = nextStartDistance;
						if (isOpposite) {
							reversed = !reversed;
						}
					}
					startUp(departureIndex, sidingDepartureTime);
				}
			} else {
				// Stopped anywhere else
				if (vehicleExtraData.getPowerLevel() > 0 && railBlockedDistance(currentIndex, railProgress, 0, vehiclePositions, true, false) < 0) {
					startUp(departureIndex, sidingDepartureTime);
				}
			}
		} else {
			if (railProgress == pathData.getStartDistance()) {
				// Stopped behind a node
				final PathData currentPathData = Utilities.getElement(vehicleExtraData.immutablePath, currentIndex - 1);
				final PathData nextPathData = Utilities.getElement(vehicleExtraData.immutablePath, vehicleExtraData.getRepeatIndex2() > 0 && currentIndex >= vehicleExtraData.getRepeatIndex2() ? vehicleExtraData.getRepeatIndex1() : currentIndex);
				final boolean isOpposite = currentPathData != null && nextPathData != null && currentPathData.isOppositeRail(nextPathData);
				final double nextStartDistance = nextPathData == null ? 0 : nextPathData.getStartDistance() + (isOpposite ? vehicleExtraData.getTotalVehicleLength() : 0);
				final long totalDwellMillis = currentPathData == null ? 0 : currentPathData.getDwellTime();
				final long doorCloseTime = Math.max(totalDwellMillis / 2, totalDwellMillis - DOOR_MOVE_TIME - DOOR_DELAY);

				if (totalDwellMillis > 0 && elapsedDwellTime >= DOOR_DELAY && elapsedDwellTime < doorCloseTime) {
					vehicleExtraData.openDoors();
					lastMovementMillis = simulator.getCurrentMillis();
				} else if (elapsedDwellTime >= doorCloseTime && railBlockedDistance(currentIndex, nextStartDistance, 0, vehiclePositions, true, false) < 0) {
					if (doorCooldown == 0) {
						railProgress = nextStartDistance;
						if (isOpposite) {
							reversed = !reversed;
						}
					}
					startUp(departureIndex, sidingDepartureTime);
				}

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
			} else {
				// Stopped anywhere else
				if (railBlockedDistance(currentIndex, railProgress, 0, vehiclePositions, true, false) < 0) {
					startUp(departureIndex, sidingDepartureTime);
				}
			}
		}
	}

	// Pure query: a held entry can hide a closer train-spacing constraint, even during cooldown.
	private double limitByActiveRoutes(ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> positions,
	                                   int currentIndex, double plannedStop, double brakingDistance, long millisElapsed) {
		// advanceMotion uses the updated speed for the entire step.
		final double targetBound = isCurrentlyManual() ? vehicleExtraData.getMaxManualSpeed() :
				vehicleExtraData.immutablePath.get(currentIndex).getSpeedLimitMetersPerMillisecond() * deviationSpeedAdjustment;
		final double stepBound = Math.max(Math.max(speed, SidingCommon.ACCELERATION_DEFAULT), targetBound) * millisElapsed;
		final double gap = transportMode.stoppingSpace;
		final double searchEnd = Math.min(plannedStop, railProgress + Math.max(brakingDistance, stepBound)) + gap;
		final int size = vehicleExtraData.getRepeatIndex2() > 0 ? vehicleExtraData.getRepeatIndex2() : vehicleExtraData.immutablePath.size();
		double limit = plannedStop;
		boolean foundEntry = false;
		for (int i = currentIndex; i < size; i++) {
			final PathData section = vehicleExtraData.immutablePath.get(i);
			final double start = Math.max(railProgress, section.getStartDistance());
			final double end = Math.min(searchEnd, limit + gap);
			if (start >= end) break;
			if (!foundEntry) {
				if (!section.getRail().isPathProtected()) continue;
				foundEntry = true;
				limit = Math.min(limit, start);
			}
			// A short first rail need not contain the whole gap. Check both frames, with no color writes.
			final DoubleDoubleImmutablePair bounds = getBlockedBounds(section, start, Math.min(end, limit + gap));
			for (final var frame : positions) {
				final VehiclePosition other = Data.tryGet(frame, section.getOrderedPosition1(), section.getOrderedPosition2());
				if (other == null) continue;
				final double overlap = other.getClosestOverlap(bounds.leftDouble(), bounds.rightDouble(), section.reversePositions, id);
				if (overlap >= 0) limit = Math.min(limit, Math.max(railProgress, start + overlap - gap));
			}
		}
		return limit;
	}

	private double safeStoppingDistance() {
		return 0.5 * speed * speed / vehicleExtraData.getDeceleration() * (isCurrentlyManual() ? POWER_LEVEL_RATIO : 1);
	}

	private void simulateMoving(long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, int currentIndex) {
		final double stoppingPoint;
		final double speedTarget;
		final int powerLevel;

		lastMovementMillis = simulator.getCurrentMillis();
		final double safeStoppingDistance = safeStoppingDistance(); // when on manual mode, check for blocked rails on the lowest deceleration (B1)
		final double hardStoppingDistance = 0.5 * speed * speed / (SidingCommon.MAX_ACCELERATION * 2);

		// Set the stopping point
		if (transportMode.continuousMovement) {
			stoppingPoint = Double.MAX_VALUE;
			if (vehicleExtraData.immutablePath.get(currentIndex).getDwellTime() > 0) {
				vehicleExtraData.openDoors();
			} else {
				vehicleExtraData.closeDoors();
			}
		} else {
			final double plannedStop = getPathStoppingPoint();
			final double pathStoppingPoint = vehiclePositions != null && simulator.trainSignaling.hasActiveRuns() ?
					limitByActiveRoutes(vehiclePositions, currentIndex, plannedStop, safeStoppingDistance, millisElapsed) : plannedStop;
			if (stoppingCooldown > 0) {
				stoppingPoint = Math.min(vehicleExtraData.getStoppingPoint(), pathStoppingPoint);
			} else {
				final double railBlockedDistance = railBlockedDistance(currentIndex, railProgress, safeStoppingDistance, vehiclePositions, true, false);
				if (railBlockedDistance < 0) {
					stoppingPoint = pathStoppingPoint;
				} else {
					// Set the stopping point to the blocked position
					stoppingPoint = Math.min(railBlockedDistance + railProgress, pathStoppingPoint);
					stoppingCooldown = 1000;
				}
			}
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
				final double upcomingSlowerSpeed = Siding.getUpcomingSlowerSpeed(vehicleExtraData.immutablePath, currentIndex, railProgress, speed, vehicleExtraData.getDeceleration());
				if (upcomingSlowerSpeed >= 0 && upcomingSlowerSpeed < speed) {
					speedTarget = upcomingSlowerSpeed * deviationSpeedAdjustment;
					powerLevel = -POWER_LEVEL_RATIO;
				} else {
					speedTarget = vehicleExtraData.immutablePath.get(currentIndex).getSpeedLimitMetersPerMillisecond() * deviationSpeedAdjustment;
					powerLevel = Double.compare(speedTarget, speed) * POWER_LEVEL_RATIO;
				}
			}
		}

		// Sync to the client
		vehicleExtraData.setStoppingPoint(stoppingPoint);
		vehicleExtraData.setSpeedTarget(speedTarget);
		vehicleExtraData.setPowerLevel(powerLevel);

		if (advanceMotion(millisElapsed)) {
			updateDeviation();
			atoOverride = false;
			vehicleExtraData.setPowerLevel(Math.min(vehicleExtraData.getPowerLevel(), -1));
		}
	}

	/**
	 * Gets the stopping point of the path (a platform, a turnback, or the end of the route).
	 *
	 * @return the position (not the index) of the stop
	 */
	private double getPathStoppingPoint() {
		final double stoppingPointByStoppingIndex;
		final PathData pathDataAto = Utilities.getElement(vehicleExtraData.immutablePath, (int) nextStoppingIndexAto);
		final boolean pastAtoStoppingPoint = pathDataAto != null && railProgress > pathDataAto.getEndDistance();
		final int nextStoppingIndex = (int) (isCurrentlyManual() || pastAtoStoppingPoint ? nextStoppingIndexManual : nextStoppingIndexAto);

		if (nextStoppingIndex >= vehicleExtraData.immutablePath.size() - 1) {
			// Set the stopping point to the end of the whole journey
			stoppingPointByStoppingIndex = vehicleExtraData.getTotalDistance() - (vehicleExtraData.getRepeatIndex2() > 0 ? 0 : (vehicleExtraData.getRailLength() - vehicleExtraData.getTotalVehicleLength()) / 2);
		} else {
			// Set the stopping point to the next expected platform or turnback
			stoppingPointByStoppingIndex = vehicleExtraData.immutablePath.get(nextStoppingIndex).getEndDistance();
		}

		if (pastAtoStoppingPoint) {
			setNextStoppingIndex();
		}

		return stoppingPointByStoppingIndex;
	}

	private boolean isCurrentlyManual() {
		return !atoOverride && manualCooldown > 0;
	}

	private void setNextStoppingIndex() {
		nextStoppingIndexAto = vehicleExtraData.immutablePath.size() - 1;
		nextStoppingIndexManual = nextStoppingIndexAto;
		vehicleExtraData.setStoppingPoint(vehicleExtraData.getTotalDistance());
		for (int i = Utilities.getIndexFromConditionalList(vehicleExtraData.immutablePath, railProgress); i < vehicleExtraData.immutablePath.size(); i++) {
			final PathData pathData = vehicleExtraData.immutablePath.get(i);
			if (pathData.getDwellTime() > 0) {
				if (vehicleExtraData.getIsManualAllowed()) {
					nextStoppingIndexAto = Math.min(nextStoppingIndexAto, i);
					// Find the next turnback
					if (i < vehicleExtraData.immutablePath.size() - 1 && vehicleExtraData.immutablePath.get(i + 1).isOppositeRail(pathData)) {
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
		final @Nullable Position[] minMaxPositions = {null, null};
		int index = currentIndex;

		while (index >= 0) {
			final PathData pathData = vehicleExtraData.immutablePath.get(index);
			final Position position1 = pathData.getOrderedPosition1();
			final Position position2 = pathData.getOrderedPosition2();
			minMaxPositions[0] = Position.getMin(minMaxPositions[0], Position.getMin(position1, position2));
			minMaxPositions[1] = Position.getMax(minMaxPositions[1], Position.getMax(position1, position2));

			if (railProgress - vehicleExtraData.getTotalVehicleLength() > pathData.getEndDistance()) {
				break;
			}

			if (!transportMode.continuousMovement) {
				final DoubleDoubleImmutablePair blockedBounds = getBlockedBounds(pathData, railProgress - vehicleExtraData.getTotalVehicleLength(), railProgress - 0.01);
				if (blockedBounds.rightDouble() - blockedBounds.leftDouble() > 0.01) {
					// Include index 0 so a vehicle that has just left the siding reserves its first segment.
					if (getIsOnRoute()) {
						Data.put(vehiclePositions, position1, position2, vehiclePosition -> {
							final VehiclePosition newVehiclePosition = vehiclePosition == null ? new VehiclePosition() : vehiclePosition;
							newVehiclePosition.addSegment(blockedBounds.leftDouble(), blockedBounds.rightDouble(), id);
							return newVehiclePosition;
						}, Object2ObjectAVLTreeMap::new);
						pathData.isSignalBlocked(id, Rail.BlockReservation.CURRENTLY_RESERVE);
					}
				}
			}

			index--;
		}

		if (siding != null) {
			if (siding.getArea() != null) {
				// Snapshot this step before updating the platform info, rider list and manual status.
				final boolean needsUpdate = vehicleExtraData.checkForUpdate();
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

	/**
	 * Checks if the rails ahead are clear up to a certain point (in terms of other vehicles or signals).
	 *
	 * @return the distance until the rail is blocked or -1 if there is nothing in front
	 */
	private double railBlockedDistance(int currentIndex, double checkRailProgress, double checkDistance, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, boolean reserveRail, boolean secondPass) {
		// startUp moves the head a small distance, even before the next moving step.
		if (checkDistance == 0 && checkRailProgress == railProgress && vehiclePositions != null && simulator.trainSignaling.hasActiveRuns()) {
			final double startHead = railProgress + SidingCommon.ACCELERATION_DEFAULT;
			if (limitByActiveRoutes(vehiclePositions, currentIndex, startHead, SidingCommon.ACCELERATION_DEFAULT, 0) < startHead) return 0;
		}
		int index = currentIndex;

		while (vehiclePositions != null && index < vehicleExtraData.immutablePath.size()) {
			final PathData pathData = vehicleExtraData.immutablePath.get(index);
			final double checkRailProgressEnd = checkRailProgress + checkDistance + transportMode.stoppingSpace;

			if (pathData.getStartDistance() >= checkRailProgressEnd) {
				return -1;
			}

			final double blockedStartOffset = Math.max(0, pathData.getStartDistance() - checkRailProgress);

			if (checkAndBlockSignal(index, vehiclePositions, reserveRail, secondPass)) {
				return blockedStartOffset;
			} else if (Utilities.isIntersecting(pathData.getStartDistance(), pathData.getEndDistance(), checkRailProgress, checkRailProgressEnd)) {
				final DoubleDoubleImmutablePair blockedBounds = getBlockedBounds(pathData, checkRailProgress, checkRailProgressEnd);
				for (int i = 0; i < 2; i++) {
					final VehiclePosition vehiclePosition = Data.tryGet(vehiclePositions.get(i), pathData.getOrderedPosition1(), pathData.getOrderedPosition2());
					if (vehiclePosition != null) {
						final double closestOverlap = vehiclePosition.getClosestOverlap(blockedBounds.leftDouble(), blockedBounds.rightDouble(), pathData.reversePositions, id);
						if (closestOverlap >= 0) {
							return Math.max(0, blockedStartOffset + closestOverlap - transportMode.stoppingSpace);
						}
					}
				}
			}

			index++;
		}

		return -1;
	}

	/**
	 * If a signal block is encountered, first check if the path after the entire block is clear. If so, reserve the signal block.
	 *
	 * @return if the vehicle should stop
	 */
	private boolean checkAndBlockSignal(int currentIndex, ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, boolean reserveRail, boolean secondPass) {
		final PathData firstPathData = vehicleExtraData.immutablePath.get(currentIndex);

		if (firstPathData.getRail().isPathProtected()) return true;
		if (secondPass) {
			return firstPathData.isSignalBlocked(id, Rail.BlockReservation.DO_NOT_RESERVE);
		} else {
			final IntAVLTreeSet signalColors = firstPathData.getSignalColors();
			final boolean hasAlpha = signalColors.intStream().anyMatch(signalColor -> (signalColor & 0xFF000000) != 0);
			int index = currentIndex + 1;

			while (!signalColors.isEmpty() && index < vehicleExtraData.immutablePath.size()) {
				final PathData pathData = vehicleExtraData.immutablePath.get(index);

				if (pathData.getSignalColors().intStream().noneMatch(signalColors::contains)) {
					// Only reserve the signal block after checking if the path after the signal block is clear, not before!
					final double railBlockedDistance = hasAlpha ? railBlockedDistance(index, pathData.getStartDistance(), vehicleExtraData.getTotalVehicleLength(), vehiclePositions, false, true) : -1;
					return railBlockedDistance >= 0 && railBlockedDistance < vehicleExtraData.getTotalVehicleLength() || firstPathData.isSignalBlocked(id, reserveRail ? Rail.BlockReservation.PRE_RESERVE : Rail.BlockReservation.DO_NOT_RESERVE);
				}

				index++;
			}

			return false;
		}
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
